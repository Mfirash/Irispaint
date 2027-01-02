package io.github.mfirash.irispaint;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.IntConsumer;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFormattedTextField;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JToolBar;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.NumberFormatter;

final class PaintWindow extends JFrame {
    private final PaintDocument document = new PaintDocument();
    private final PaintCanvas canvas = new PaintCanvas(document);
    private final DefaultListModel<String> layerListModel = new DefaultListModel<>();
    private final JList<String> layerList = new JList<>(layerListModel);
    private final JLabel zoomLabel = new JLabel("100%");
    private final JFormattedTextField layerOpacity;
    private DockingWorkspace dockingWorkspace;
    private PaintCanvas.Tool activeTool = PaintCanvas.Tool.BRUSH;
    private PaintCanvas.PrimitiveShape primitiveShape = PaintCanvas.PrimitiveShape.LINE;
    private PaintCanvas.LassoMode lassoMode = PaintCanvas.LassoMode.SELECT;
    private JButton activeToolButton;
    private File currentLpngFile;

    PaintWindow() {
        super("Iris Paint");
        layerOpacity = createNumberField(0, 100, 100, this::setLayerOpacity);
        canvas.setZoomChangedListener(() -> zoomLabel.setText(formatZoom()));
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent event) {
                System.exit(0);
            }
        });
        setLayout(new BorderLayout());
        setMinimumSize(new Dimension(900, 650));
        dockingWorkspace = createDockingWorkspace();
        installImageDropHandler();
        setJMenuBar(createMenuBar());

        add(dockingWorkspace, BorderLayout.CENTER);
        installShortcuts();
        refreshLayerList();
        pack();
        canvas.centerDocumentOriginInViewport();
        setLocationRelativeTo(null);

        SwingUtilities.invokeLater(this::promptStartupCanvas);
    }

    private DockingWorkspace createDockingWorkspace() {
        JScrollPane scrollPane = new JScrollPane(canvas);
        scrollPane.getViewport().setBackground(new Color(90, 90, 90));
        DockingWorkspace workspace = new DockingWorkspace(this, scrollPane);
        workspace.addPanel("Tools", createToolsPanel(), DockingWorkspace.Position.TOP);
        workspace.addPanel("Layers", createLayersPanel(), DockingWorkspace.Position.LEFT);
        workspace.addPanel("Color and Brush Size", createColorAndBrushPanel(),
                DockingWorkspace.Position.RIGHT);
        workspace.addPanel("Zoom and History", createZoomAndHistoryPanel(),
                DockingWorkspace.Position.BOTTOM);
        return workspace;
    }

    private void installImageDropHandler() {
        canvas.setTransferHandler(new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDrop()
                        && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) {
                    return false;
                }
                Point dropPoint = support.getDropLocation().getDropPoint();
                Point documentPoint = canvas.toDocumentPoint(dropPoint);
                if (documentPoint == null) {
                    JOptionPane.showMessageDialog(PaintWindow.this,
                            "Drop the image onto the canvas area.",
                            "Image Import", JOptionPane.INFORMATION_MESSAGE);
                    return false;
                }
                try {
                    Object transferData = support.getTransferable()
                            .getTransferData(DataFlavor.javaFileListFlavor);
                    if (!(transferData instanceof List<?> files) || files.size() != 1
                            || !(files.get(0) instanceof File file)) {
                        JOptionPane.showMessageDialog(PaintWindow.this,
                                "Drop one image file at a time.",
                                "Image Import", JOptionPane.INFORMATION_MESSAGE);
                        return false;
                    }
                    BufferedImage image = ImageIO.read(file);
                    if (image == null) {
                        JOptionPane.showMessageDialog(PaintWindow.this,
                                "The dropped file is not a supported image: " + file.getName(),
                                "Image Import", JOptionPane.ERROR_MESSAGE);
                        return false;
                    }
                    if ((support.getSourceDropActions() & TransferHandler.COPY) != 0) {
                        support.setDropAction(TransferHandler.COPY);
                    }
                    showImageImportMenu(image, documentPoint, dropPoint, file.getName());
                    return true;
                } catch (UnsupportedFlavorException | IOException exception) {
                    JOptionPane.showMessageDialog(PaintWindow.this,
                            "Could not read the dropped image: " + exception.getMessage(),
                            "Image Import", JOptionPane.ERROR_MESSAGE);
                    return false;
                }
            }
        });
    }

    private void showImageImportMenu(BufferedImage image, Point center, Point dropPoint,
            String fileName) {
        JPopupMenu menu = new JPopupMenu("Import " + fileName);
        JMenuItem newLayer = new JMenuItem("Import as new layer");
        newLayer.setToolTipText("Create a new layer containing the dropped image");
        newLayer.addActionListener(event -> importDroppedImage(image, center, true));
        menu.add(newLayer);

        JMenuItem merge = new JMenuItem("Merge into active layer");
        merge.setToolTipText("Draw the dropped image onto the current layer");
        merge.addActionListener(event -> importDroppedImage(image, center, false));
        menu.add(merge);
        menu.show(canvas, dropPoint.x, dropPoint.y);
    }

    private void importDroppedImage(BufferedImage image, Point center, boolean asNewLayer) {
        canvas.importImage(image, center, asNewLayer);
        refreshLayerList();
    }

    private void promptStartupCanvas() {
        int[] chosen = showCanvasSizeDialog("New Canvas", document.getWidth(), document.getHeight());
        if (chosen != null) {
            document.reset(chosen[0], chosen[1]);
            currentLpngFile = null;
            canvas.clearSelection();
            refreshLayerList();
            canvas.centerDocumentOriginInViewport();
        }
    }

    private void createNewCanvasFromMenu() {
        int[] chosen = showCanvasSizeDialog("New Canvas", document.getWidth(), document.getHeight());
        if (chosen != null) {
            document.reset(chosen[0], chosen[1]);
            currentLpngFile = null;
            canvas.clearSelection();
            refreshLayerList();
            canvas.centerDocumentOriginInViewport();
        }
    }

    private void resizeCurrentCanvasFromMenu() {
        int[] chosen = showCanvasSizeDialog("Canvas Size", document.getWidth(), document.getHeight());
        if (chosen != null) {
            PaintDocument.Snapshot before = document.snapshot();
            document.resizeCanvas(chosen[0], chosen[1]);
            document.commit(before);
            canvas.clearSelection();
            refreshLayerList();
            canvas.centerDocumentOriginInViewport();
        }
    }

    private int[] showCanvasSizeDialog(String title, int initialWidth, int initialHeight) {
        String[] presets = {
            "Custom...",
            "1000 x 700",
            "1280 x 720",
            "1920 x 1080",
            "1024 x 1024",
            "2048 x 2048"
        };
        JComboBox<String> presetBox = new JComboBox<>(presets);
        JFormattedTextField widthField = createNumberField(1, PaintDocument.MAX_DIMENSION,
                initialWidth, ignored -> { });
        JFormattedTextField heightField = createNumberField(1, PaintDocument.MAX_DIMENSION,
                initialHeight, ignored -> { });
        widthField.setColumns(6);
        heightField.setColumns(6);

        presetBox.addActionListener(e -> {
            String selected = (String) presetBox.getSelectedItem();
            if (selected != null && selected.contains(" x ")) {
                String[] parts = selected.split(" x ");
                widthField.setValue(Integer.valueOf(parts[0].trim()));
                heightField.setValue(Integer.valueOf(parts[1].trim()));
            }
        });

        JPanel panel = new JPanel(new GridLayout(3, 2, 8, 8));
        panel.add(new JLabel("Preset:"));
        panel.add(presetBox);
        panel.add(new JLabel("Width (px):"));
        panel.add(widthField);
        panel.add(new JLabel("Height (px):"));
        panel.add(heightField);

        while (true) {
            int result = JOptionPane.showConfirmDialog(this, panel, title,
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (result != JOptionPane.OK_OPTION) {
                return null;
            }
            try {
                int w = ((Number) widthField.getValue()).intValue();
                int h = ((Number) heightField.getValue()).intValue();
                PaintDocument.validateDimensions(w, h);
                return new int[]{w, h};
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage(),
                        "Invalid Canvas Size", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private JMenuBar createMenuBar() {
        JMenuBar menuBar = new JMenuBar();
        JMenu fileMenu = new JMenu("File");
        JMenu editMenu = new JMenu("Edit");
        JMenu viewMenu = new JMenu("View");
        JMenu canvasMenu = new JMenu("Canvas");
        JMenu helpMenu = new JMenu("Help");

        JMenuItem cut = new JMenuItem("Cut");
        cut.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.CTRL_DOWN_MASK));
        cut.addActionListener(event -> canvas.cutSelection());
        editMenu.add(cut);
        JMenuItem copy = new JMenuItem("Copy");
        copy.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK));
        copy.addActionListener(event -> canvas.copySelection());
        editMenu.add(copy);
        JMenuItem paste = new JMenuItem("Paste");
        paste.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK));
        paste.addActionListener(event -> canvas.pasteSelection());
        editMenu.add(paste);
        JMenuItem delete = new JMenuItem("Delete");
        delete.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0));
        delete.addActionListener(event -> canvas.deleteSelection());
        editMenu.add(delete);

        for (String title : dockingWorkspace.getPanelTitles()) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(title,
                    dockingWorkspace.isPanelVisible(title));
            item.addActionListener(event ->
                    dockingWorkspace.setPanelVisible(title, item.isSelected()));
            viewMenu.add(item);
        }

        JMenuItem about = new JMenuItem("Credits");
        about.addActionListener(event -> JOptionPane.showMessageDialog(this,
                "Created by Muhammad firash",
                "Credits", JOptionPane.INFORMATION_MESSAGE));
        helpMenu.add(about);

        JMenuItem newCanvasItem = new JMenuItem("New Canvas...");
        newCanvasItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK));
        newCanvasItem.addActionListener(event -> createNewCanvasFromMenu());
        canvasMenu.add(newCanvasItem);

        JMenuItem canvasSizeItem = new JMenuItem("Canvas Size...");
        canvasSizeItem.addActionListener(event -> resizeCurrentCanvasFromMenu());
        canvasMenu.add(canvasSizeItem);

        JMenuItem open = new JMenuItem("Open LPNG...");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK));
        open.addActionListener(event -> openLpng());
        fileMenu.add(open);

        JMenuItem save = new JMenuItem("Save (LPNG)");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK));
        save.addActionListener(event -> saveLpng());
        fileMenu.add(save);

        JMenuItem saveAsPng = new JMenuItem("Save As (PNG)...");
        saveAsPng.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S,
                InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        saveAsPng.addActionListener(event -> saveImage());
        fileMenu.add(saveAsPng);

        menuBar.add(fileMenu);
        menuBar.add(editMenu);
        menuBar.add(viewMenu);
        menuBar.add(canvasMenu);
        menuBar.add(helpMenu);
        return menuBar;
    }

    private JToolBar createToolsPanel() {
        JToolBar toolbar = new JToolBar();
        toolbar.setFloatable(false);
        addToolSplitButton(toolbar);
        addPrimitiveSplitButton(toolbar);
        addLassoSplitButton(toolbar);

        JButton clearSelection = new JButton("Deselect");
        clearSelection.setToolTipText("Clear the current selection");
        clearSelection.addActionListener(e -> canvas.clearSelection());
        toolbar.add(clearSelection);
        JButton copy = new JButton("Copy");
        copy.setToolTipText("Copy selection (Ctrl+C)");
        copy.addActionListener(event -> canvas.copySelection());
        toolbar.add(copy);
        JButton cut = new JButton("Cut");
        cut.setToolTipText("Cut selection (Ctrl+X)");
        cut.addActionListener(event -> canvas.cutSelection());
        toolbar.add(cut);
        JButton paste = new JButton("Paste");
        paste.setToolTipText("Paste selection (Ctrl+V)");
        paste.addActionListener(event -> canvas.pasteSelection());
        toolbar.add(paste);
        JButton delete = new JButton("Delete");
        delete.addActionListener(event -> canvas.deleteSelection());
        toolbar.add(delete);
        JToggleButton mirror = new JToggleButton("Mirror");
        mirror.setToolTipText(
                "Mirror drawing; drag the line to move it or its circle to rotate");
        mirror.addActionListener(event -> canvas.setMirrorEnabled(mirror.isSelected()));
        toolbar.add(mirror);
        JButton setMirrorLine = new JButton("Set Mirror Line");
        setMirrorLine.setToolTipText("Drag to set the line; its midpoint snaps to an 8-pixel "
                + "grid and its angle to 15 degrees");
        setMirrorLine.addActionListener(event -> {
            mirror.setSelected(true);
            canvas.setMirrorEnabled(true);
            canvas.beginMirrorLinePlacement();
        });
        toolbar.add(setMirrorLine);
        return toolbar;
    }

    private JToolBar createZoomAndHistoryPanel() {
        JToolBar toolbar = new JToolBar();
        toolbar.setFloatable(false);
        JButton undo = new JButton("Undo");
        undo.addActionListener(e -> {
            if (document.undo()) {
                refreshLayerList();
            }
        });
        toolbar.add(undo);
        JButton redo = new JButton("Redo");
        redo.addActionListener(e -> {
            if (document.redo()) {
                refreshLayerList();
            }
        });
        toolbar.add(redo);

        JButton zoomOut = new JButton("-");
        zoomOut.setToolTipText("Zoom out");
        zoomOut.addActionListener(e -> canvas.zoomOut());
        toolbar.add(zoomOut);
        toolbar.add(zoomLabel);
        JButton zoomIn = new JButton("+");
        zoomIn.setToolTipText("Zoom in");
        zoomIn.addActionListener(e -> canvas.zoomIn());
        toolbar.add(zoomIn);
        JButton zoomToFit = new JButton("Fit");
        zoomToFit.setToolTipText("Fit the full canvas in the workspace");
        zoomToFit.addActionListener(e -> canvas.zoomToFit());
        toolbar.add(zoomToFit);
        return toolbar;
    }

    private JPanel createColorAndBrushPanel() {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        JButton colorButton = new JButton("Color");
        colorButton.setOpaque(true);
        colorButton.setBackground(Color.BLACK);
        colorButton.setForeground(Color.WHITE);
        ColorWheel colorWheel = new ColorWheel(Color.BLACK, color -> {
            canvas.setColor(color);
            updateColorButton(colorButton, color);
        });
        canvas.setColorChangedListener(color -> {
            colorWheel.setColorFromCanvas(color);
            updateColorButton(colorButton, color);
        });
        colorButton.addActionListener(e -> {
            Color chosen = javax.swing.JColorChooser.showDialog(this, "Choose brush color",
                    colorWheel.getColor());
            if (chosen != null) {
                colorWheel.setColor(chosen);
            }
        });
        colorButton.setToolTipText("Choose a custom color");

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 2));
        controls.add(colorButton);
        controls.add(new JLabel("Size"));
        JFormattedTextField brushSize = createNumberField(0, 999, 12, canvas::setBrushSize);
        brushSize.setToolTipText("Brush size (1-80)");
        controls.add(brushSize);

        panel.add(colorWheel, BorderLayout.CENTER);
        panel.add(controls, BorderLayout.SOUTH);
        return panel;
    }

    private void updateColorButton(JButton button, Color color) {
        button.setBackground(color);
        button.setForeground(color.getRed() + color.getGreen() + color.getBlue() < 384
                ? Color.WHITE : Color.BLACK);
    }

    private void addToolSplitButton(JToolBar toolbar) {
        JPanel splitButton = new JPanel(new BorderLayout());
        activeToolButton = new JButton(toolName(activeTool));
        activeToolButton.setMargin(new Insets(2, 8, 2, 8));
        activeToolButton.addActionListener(event -> selectTool(activeTool));

        JButton menuButton = new JButton("\u25BE");
        menuButton.setMargin(new Insets(2, 5, 2, 5));
        menuButton.setToolTipText("Choose a tool (keys 0-9)");
        JPopupMenu toolMenu = new JPopupMenu();
        PaintCanvas.Tool[] tools = {
            PaintCanvas.Tool.BRUSH, PaintCanvas.Tool.ERASER, PaintCanvas.Tool.BUCKET,
            PaintCanvas.Tool.SELECT, PaintCanvas.Tool.LASSO, PaintCanvas.Tool.PRIMITIVE,
            PaintCanvas.Tool.HAND, PaintCanvas.Tool.EYEDROPPER, PaintCanvas.Tool.PENCIL,
            PaintCanvas.Tool.PIXEL_ERASER
        };
        for (PaintCanvas.Tool tool : tools) {
            JMenuItem item = new JMenuItem(toolKey(tool) + "  " + toolName(tool));
            item.setToolTipText(toolTooltip(tool));
            item.addActionListener(event -> selectTool(tool));
            toolMenu.add(item);
        }
        menuButton.addActionListener(event ->
                toolMenu.show(menuButton, 0, menuButton.getHeight()));

        splitButton.add(activeToolButton, BorderLayout.CENTER);
        splitButton.add(menuButton, BorderLayout.EAST);
        toolbar.add(splitButton);
        activeToolButton.setToolTipText(toolTooltip(activeTool));
    }

    private void addPrimitiveSplitButton(JToolBar toolbar) {
        JPanel splitButton = new JPanel(new BorderLayout());
        JButton primitiveButton = new JButton("Primitive: " + primitiveName(primitiveShape));
        primitiveButton.setMargin(new Insets(2, 8, 2, 8));
        primitiveButton.setToolTipText("Use the selected primitive shape");
        primitiveButton.addActionListener(event -> selectTool(PaintCanvas.Tool.PRIMITIVE));

        JButton menuButton = new JButton("\u25BE");
        menuButton.setMargin(new Insets(2, 5, 2, 5));
        menuButton.setToolTipText("Choose a primitive shape");
        JPopupMenu primitiveMenu = new JPopupMenu();
        for (PaintCanvas.PrimitiveShape primitive : PaintCanvas.PrimitiveShape.values()) {
            JMenuItem item = new JMenuItem(primitiveName(primitive));
            item.addActionListener(event -> {
                primitiveShape = primitive;
                primitiveButton.setText("Primitive: " + primitiveName(primitive));
                primitiveButton.setToolTipText(primitiveName(primitive) + " primitive");
                canvas.setPrimitiveShape(primitive);
            });
            primitiveMenu.add(item);
        }
        menuButton.addActionListener(event ->
                primitiveMenu.show(menuButton, 0, menuButton.getHeight()));

        splitButton.add(primitiveButton, BorderLayout.CENTER);
        splitButton.add(menuButton, BorderLayout.EAST);
        toolbar.add(splitButton);
    }

    private void addLassoSplitButton(JToolBar toolbar) {
        JPanel splitButton = new JPanel(new BorderLayout());
        JButton lassoButton = new JButton("Lasso: " + lassoModeName(lassoMode));
        lassoButton.setMargin(new Insets(2, 8, 2, 8));
        lassoButton.setToolTipText("Use the selected lasso mode");
        lassoButton.addActionListener(event -> selectTool(PaintCanvas.Tool.LASSO));

        JButton menuButton = new JButton("\u25BE");
        menuButton.setMargin(new Insets(2, 5, 2, 5));
        menuButton.setToolTipText("Choose whether the lasso selects or fills");
        JPopupMenu lassoMenu = new JPopupMenu();
        for (PaintCanvas.LassoMode mode : PaintCanvas.LassoMode.values()) {
            JMenuItem item = new JMenuItem(lassoModeName(mode));
            item.setToolTipText(mode == PaintCanvas.LassoMode.FILL
                    ? "Draw a lasso and fill its enclosed area"
                    : "Draw a lasso to create a selection");
            item.addActionListener(event -> {
                lassoMode = mode;
                lassoButton.setText("Lasso: " + lassoModeName(mode));
                lassoButton.setToolTipText(item.getToolTipText());
                selectTool(PaintCanvas.Tool.LASSO);
                canvas.setLassoMode(mode);
            });
            lassoMenu.add(item);
        }
        menuButton.addActionListener(event ->
                lassoMenu.show(menuButton, 0, menuButton.getHeight()));

        splitButton.add(lassoButton, BorderLayout.CENTER);
        splitButton.add(menuButton, BorderLayout.EAST);
        toolbar.add(splitButton);
    }

    private String lassoModeName(PaintCanvas.LassoMode mode) {
        String name = mode.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private String primitiveName(PaintCanvas.PrimitiveShape primitive) {
        String name = primitive.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private String toolName(PaintCanvas.Tool tool) {
        if (tool == PaintCanvas.Tool.PIXEL_ERASER) {
            return "Pixel Eraser";
        }
        String name = tool.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private void selectTool(PaintCanvas.Tool tool) {
        activeTool = tool;
        canvas.setTool(tool);
        activeToolButton.setText(toolName(tool));
        activeToolButton.setToolTipText(toolTooltip(tool));
    }

    private String toolTooltip(PaintCanvas.Tool tool) {
        if (tool == PaintCanvas.Tool.PENCIL) {
            return "Draw one-pixel, hard-edged strokes (key " + toolKey(tool) + ")";
        }
        if (tool == PaintCanvas.Tool.PIXEL_ERASER) {
            return "Erase one pixel at a time with hard-edged strokes (key "
                    + toolKey(tool) + ")";
        }
        if (tool == PaintCanvas.Tool.SELECT) {
            return "Select, move, resize with handles, or rotate with the top handle (key "
                    + toolKey(tool) + ")";
        }
        if (tool == PaintCanvas.Tool.HAND) {
            return "Drag to pan around the canvas (key " + toolKey(tool) + ")";
        }
        return toolName(tool) + " tool (key " + toolKey(tool) + ")";
    }

    private int toolKey(PaintCanvas.Tool tool) {
        switch (tool) {
            case BRUSH: return 1;
            case ERASER: return 2;
            case BUCKET: return 3;
            case SELECT: return 4;
            case LASSO: return 5;
            case PRIMITIVE: return 6;
            case HAND: return 7;
            case EYEDROPPER: return 8;
            case PENCIL: return 9;
            case PIXEL_ERASER: return 0;
            default: return 0;
        }
    }

    private void installToolShortcuts() {
        int[] keyCodes = {
            KeyEvent.VK_1, KeyEvent.VK_2, KeyEvent.VK_3, KeyEvent.VK_4,
            KeyEvent.VK_5, KeyEvent.VK_6, KeyEvent.VK_7, KeyEvent.VK_8, KeyEvent.VK_9,
            KeyEvent.VK_0
        };
        PaintCanvas.Tool[] tools = {
            PaintCanvas.Tool.BRUSH, PaintCanvas.Tool.ERASER, PaintCanvas.Tool.BUCKET,
            PaintCanvas.Tool.SELECT, PaintCanvas.Tool.LASSO, PaintCanvas.Tool.PRIMITIVE,
            PaintCanvas.Tool.HAND, PaintCanvas.Tool.EYEDROPPER, PaintCanvas.Tool.PENCIL,
            PaintCanvas.Tool.PIXEL_ERASER
        };
        for (int i = 0; i < tools.length; i++) {
            PaintCanvas.Tool tool = tools[i];
            String actionName = "selectTool" + tool.name();
            getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                    KeyStroke.getKeyStroke(keyCodes[i], 0), actionName);
            getRootPane().getActionMap().put(actionName, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent event) {
                    selectTool(tool);
                }
            });
        }
    }

    private JPanel createLayersPanel() {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.setBorder(BorderFactory.createTitledBorder("Layers"));
        panel.setPreferredSize(new Dimension(190, 0));
        layerList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        layerList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && layerList.getSelectedIndex() >= 0) {
                document.setActiveLayer(layerList.getSelectedIndex());
                layerOpacity.setValue(Math.round(
                        document.getActiveLayer().opacity * 100));
                canvas.repaint();
            }
        });
        panel.add(new JScrollPane(layerList), BorderLayout.CENTER);

        JPanel controls = new JPanel(new BorderLayout(3, 3));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 2, 2));
        JButton add = new JButton("+");
        add.setToolTipText("Add layer");
        add.addActionListener(e -> {
            PaintDocument.Snapshot before = document.snapshot();
            document.addLayer();
            document.commit(before);
            refreshLayerList();
        });
        JButton remove = new JButton("-");
        remove.setToolTipText("Delete selected layer");
        remove.addActionListener(e -> {
            PaintDocument.Snapshot before = document.snapshot();
            if (document.removeActiveLayer()) {
                document.commit(before);
                refreshLayerList();
            }
        });
        JButton up = new JButton("Up");
        up.setToolTipText("Move layer up");
        up.addActionListener(e -> moveLayer(1));
        JButton down = new JButton("Down");
        down.setToolTipText("Move layer down");
        down.addActionListener(e -> moveLayer(-1));
        buttons.add(add);
        buttons.add(remove);
        buttons.add(up);
        buttons.add(down);
        controls.add(buttons, BorderLayout.NORTH);
        controls.add(new JLabel("Opacity"), BorderLayout.WEST);
        controls.add(layerOpacity, BorderLayout.SOUTH);
        panel.add(controls, BorderLayout.SOUTH);
        return panel;
    }

    private JFormattedTextField createNumberField(int minimum, int maximum, int value,
            IntConsumer onChange) {
        NumberFormatter formatter = new NumberFormatter();
        formatter.setValueClass(Integer.class);
        formatter.setMinimum(minimum);
        formatter.setMaximum(maximum);
        formatter.setAllowsInvalid(false);
        formatter.setCommitsOnValidEdit(false);

        JFormattedTextField field = new JFormattedTextField(formatter);
        field.setColumns(3);
        field.setValue(value);
        field.setFocusLostBehavior(JFormattedTextField.COMMIT_OR_REVERT);
        field.addPropertyChangeListener("value", event ->
                onChange.accept(((Number) event.getNewValue()).intValue()));
        return field;
    }

    private void setLayerOpacity(int value) {
        int currentValue = Math.round(document.getActiveLayer().opacity * 100);
        if (currentValue == value) {
            return;
        }
        PaintDocument.Snapshot before = document.snapshot();
        document.getActiveLayer().opacity = value / 100.0f;
        document.commit(before);
        canvas.repaint();
    }

    private void moveLayer(int direction) {
        PaintDocument.Snapshot before = document.snapshot();
        if (document.moveActiveLayer(direction)) {
            document.commit(before);
            refreshLayerList();
        }
    }

    private void refreshLayerList() {
        layerListModel.clear();
        for (Layer layer : document.getLayers()) {
            layerListModel.addElement(layer.name);
        }
        layerList.setSelectedIndex(document.getActiveLayerIndex());
        layerOpacity.setValue(Math.round(document.getActiveLayer().opacity * 100));
        canvas.refreshDocumentSize();
    }

    private void installShortcuts() {
        installToolShortcuts();
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.CTRL_DOWN_MASK), "cutSelection");
        getRootPane().getActionMap().put("cutSelection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                canvas.cutSelection();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copySelection");
        getRootPane().getActionMap().put("copySelection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                canvas.copySelection();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), "pasteSelection");
        getRootPane().getActionMap().put("pasteSelection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                canvas.pasteSelection();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteSelection");
        getRootPane().getActionMap().put("deleteSelection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                canvas.deleteSelection();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK), "newCanvas");
        getRootPane().getActionMap().put("newCanvas", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                createNewCanvasFromMenu();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK), "open");
        getRootPane().getActionMap().put("open", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                openLpng();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK), "undo");
        getRootPane().getActionMap().put("undo", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (document.undo()) {
                    refreshLayerList();
                }
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK), "redo");
        getRootPane().getActionMap().put("redo", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (document.redo()) {
                    refreshLayerList();
                }
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "save");
        getRootPane().getActionMap().put("save", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                saveLpng();
            }
        });
        getRootPane().getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_S,
                        InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "savePng");
        getRootPane().getActionMap().put("savePng", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                saveImage();
            }
        });
    }

    private void saveImage() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("PNG image", "png"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        file = ensureExtension(file, ".png");
        try {
            ImageIO.write(document.compositeImage(), "png", file);
        } catch (IOException exception) {
            JOptionPane.showMessageDialog(this, "Could not save image: " + exception.getMessage(),
                    "Save failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openLpng() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Layered Iris Paint image", "lpng"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        File file = chooser.getSelectedFile();
        try {
            LpngIO.LoadedDocument loaded = LpngIO.load(file);
            document.replaceLayers(loaded.layers, loaded.activeLayer, loaded.width, loaded.height);
            currentLpngFile = file;
            canvas.clearSelection();
            refreshLayerList();
            canvas.centerDocumentOriginInViewport();
        } catch (IOException | IllegalArgumentException exception) {
            JOptionPane.showMessageDialog(this, "Could not open LPNG: " + exception.getMessage(),
                    "Open failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveLpng() {
        if (currentLpngFile == null) {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileFilter(new FileNameExtensionFilter("Layered Iris Paint image", "lpng"));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            currentLpngFile = ensureExtension(chooser.getSelectedFile(), ".lpng");
        }
        try {
            LpngIO.save(document, currentLpngFile);
        } catch (IOException exception) {
            JOptionPane.showMessageDialog(this, "Could not save LPNG: " + exception.getMessage(),
                    "Save failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private File ensureExtension(File file, String extension) {
        if (file.getName().toLowerCase().endsWith(extension)) {
            return file;
        }
        return new File(file.getParentFile(), file.getName() + extension);
    }

    private String formatZoom() {
        double zoom = canvas.getZoom() * 100.0;
        return zoom < 10.0 ? String.format("%.1f%%", zoom) : String.format("%.0f%%", zoom);
    }
}