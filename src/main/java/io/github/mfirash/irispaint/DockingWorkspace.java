package io.github.mfirash.irispaint;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

final class DockingWorkspace extends JPanel {
    private static final int RIGHT_DOCK_WIDTH = 250;

    enum Position {
        LEFT, RIGHT, TOP, BOTTOM
    }

    private final JFrame owner;
    private final EnumMap<Position, JTabbedPane> docks = new EnumMap<>(Position.class);
    private final List<DockPanel> panels = new ArrayList<>();
    private final JSplitPane leftSplit;
    private final JSplitPane rightSplit;
    private final JSplitPane topSplit;
    private final JSplitPane bottomSplit;

    DockingWorkspace(JFrame owner, JComponent centerContent) {
        super(new BorderLayout());
        this.owner = owner;

        JTabbedPane left = createDock(Position.LEFT, new Dimension(205, 260));
        JTabbedPane right = createDock(Position.RIGHT,
                new Dimension(RIGHT_DOCK_WIDTH, 260));
        JTabbedPane top = createDock(Position.TOP, new Dimension(260, 78));
        JTabbedPane bottom = createDock(Position.BOTTOM, new Dimension(260, 88));

        rightSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, centerContent, right);
        rightSplit.setResizeWeight(1.0);
        configureSplit(rightSplit);
        leftSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, rightSplit);
        leftSplit.setResizeWeight(0.0);
        configureSplit(leftSplit);
        topSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, leftSplit);
        topSplit.setResizeWeight(0.0);
        configureSplit(topSplit);
        bottomSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topSplit, bottom);
        bottomSplit.setResizeWeight(1.0);
        configureSplit(bottomSplit);
        add(bottomSplit, BorderLayout.CENTER);

        SwingUtilities.invokeLater(this::restoreDockSizes);
    }

    private void configureSplit(JSplitPane split) {
        split.setContinuousLayout(true);
        split.setDividerSize(7);
        split.setBorder(BorderFactory.createEmptyBorder());
    }

    void addPanel(String title, JComponent content, Position position) {
        DockPanel panel = new DockPanel(title, content, position);
        panels.add(panel);
        addToDock(panel, position);
    }

    List<String> getPanelTitles() {
        List<String> titles = new ArrayList<>();
        for (DockPanel panel : panels) {
            titles.add(panel.title);
        }
        return titles;
    }

    boolean isPanelVisible(String title) {
        return findPanel(title).visible;
    }

    void setPanelVisible(String title, boolean visible) {
        DockPanel panel = findPanel(title);
        if (panel.visible == visible) {
            return;
        }
        panel.visible = visible;
        if (panel.floatingFrame != null) {
            panel.floatingFrame.setVisible(visible);
            if (visible) {
                panel.floatingFrame.toFront();
            }
        } else if (visible) {
            addToDock(panel, panel.position);
        } else {
            JTabbedPane tabs = docks.get(panel.position);
            int index = tabs.indexOfComponent(panel.content);
            if (index >= 0) {
                tabs.removeTabAt(index);
                updateDockVisibility(panel.position);
            }
        }
    }

    private DockPanel findPanel(String title) {
        for (DockPanel panel : panels) {
            if (panel.title.equals(title)) {
                return panel;
            }
        }
        throw new IllegalArgumentException("Unknown dock panel: " + title);
    }

    private JTabbedPane createDock(Position position, Dimension preferredSize) {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setPreferredSize(preferredSize);
        tabs.setMinimumSize(new Dimension(120, 70));
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        docks.put(position, tabs);
        return tabs;
    }

    private void addToDock(DockPanel panel, Position position) {
        removeFromCurrentHost(panel);
        panel.position = position;
        panel.visible = true;
        JTabbedPane tabs = docks.get(position);
        tabs.addTab(panel.title, panel.content);
        int index = tabs.indexOfComponent(panel.content);
        tabs.setTabComponentAt(index, createTabHeader(panel));
        tabs.setSelectedIndex(index);
        updateDockVisibility(position);
    }

    private void removeFromCurrentHost(DockPanel panel) {
        if (panel.floatingFrame != null) {
            JFrame frame = panel.floatingFrame;
            panel.floatingFrame = null;
            Container parent = panel.content.getParent();
            if (parent != null) {
                parent.remove(panel.content);
            }
            frame.dispose();
            return;
        }

        JTabbedPane tabs = docks.get(panel.position);
        int index = tabs.indexOfComponent(panel.content);
        if (index >= 0) {
            tabs.removeTabAt(index);
            updateDockVisibility(panel.position);
        }
    }

    private Component createTabHeader(DockPanel panel) {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        header.setOpaque(false);
        header.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        JLabel label = new JLabel(panel.title);
        label.setToolTipText("Drag this tab to move it; drag outside the app to detach");
        header.add(label);

        MouseAdapter listener = new MouseAdapter() {
            private Point pressPoint;
            private boolean dragging;

            @Override
            public void mousePressed(MouseEvent event) {
                if (event.isPopupTrigger()) {
                    showPanelMenu(panel, event);
                    return;
                }
                JTabbedPane tabs = docks.get(panel.position);
                if (panel.floatingFrame == null
                        && tabs.indexOfComponent(panel.content) >= 0) {
                    tabs.setSelectedComponent(panel.content);
                }
                pressPoint = event.getLocationOnScreen();
                dragging = false;
            }

            @Override
            public void mouseDragged(MouseEvent event) {
                Point current = event.getLocationOnScreen();
                if (pressPoint != null && !dragging
                        && pressPoint.distance(current) > 6) {
                    dragging = true;
                }
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                if (event.isPopupTrigger()) {
                    showPanelMenu(panel, event);
                } else if (dragging) {
                    finishDrag(panel, event.getLocationOnScreen());
                }
                pressPoint = null;
                dragging = false;
            }
        };
        header.addMouseListener(listener);
        header.addMouseMotionListener(listener);
        label.addMouseListener(listener);
        label.addMouseMotionListener(listener);
        return header;
    }

    private void showPanelMenu(DockPanel panel, MouseEvent event) {
        JPopupMenu menu = createDockMenu(panel, true);
        menu.show(event.getComponent(), event.getX(), event.getY());
    }

    private JPopupMenu createDockMenu(DockPanel panel, boolean includeFloat) {
        JPopupMenu menu = new JPopupMenu();
        for (Position position : Position.values()) {
            JMenuItem item = new JMenuItem("Dock " + panel.title + " "
                    + position.name().toLowerCase(Locale.ROOT));
            item.addActionListener(action -> addToDock(panel, position));
            menu.add(item);
        }
        if (includeFloat) {
            menu.addSeparator();
            JMenuItem floatItem = new JMenuItem("Float " + panel.title);
            floatItem.addActionListener(action -> floatPanel(panel, null));
            menu.add(floatItem);
        }
        return menu;
    }

    private void finishDrag(DockPanel panel, Point screenPoint) {
        if (owner.isShowing() && owner.getBounds().contains(screenPoint)) {
            Point workspacePoint = new Point(screenPoint);
            SwingUtilities.convertPointFromScreen(workspacePoint, this);
            addToDock(panel, findDockPosition(workspacePoint));
        } else {
            floatPanel(panel, screenPoint);
        }
    }

    private Position findDockPosition(Point point) {
        Component target = null;
        if (point.x >= 0 && point.y >= 0 && point.x < getWidth() && point.y < getHeight()) {
            target = SwingUtilities.getDeepestComponentAt(this, point.x, point.y);
        }
        if (target != null) {
            for (Position position : Position.values()) {
                if (SwingUtilities.isDescendingFrom(target, docks.get(position))) {
                    return position;
                }
            }
        }

        int horizontalDistance = point.x < getWidth() / 2
                ? point.x : getWidth() - point.x;
        int verticalDistance = point.y < getHeight() / 2
                ? point.y : getHeight() - point.y;
        if (horizontalDistance < verticalDistance) {
            return point.x < getWidth() / 2 ? Position.LEFT : Position.RIGHT;
        }
        return point.y < getHeight() / 2 ? Position.TOP : Position.BOTTOM;
    }

    private void floatPanel(DockPanel panel, Point location) {
        removeFromCurrentHost(panel);
        panel.visible = true;
        JFrame frame = new JFrame(panel.title);
        frame.setUndecorated(true);
        panel.floatingFrame = frame;
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                addToDock(panel, panel.position);
            }
        });
        JPanel floatingContents = new JPanel(new BorderLayout(0, 0));
        floatingContents.setBorder(BorderFactory.createLineBorder(
                new java.awt.Color(150, 150, 150)));
        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        JLabel title = new JLabel("\u2630  " + panel.title + "  \u2014  drag here to dock");
        title.setToolTipText("Drag this title area over the main window to dock the panel");
        header.add(title, BorderLayout.CENTER);

        JPanel dockControls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 0));
        JButton dockButton = new JButton("Dock");
        dockButton.setToolTipText("Return this panel to its previous dock");
        dockButton.addActionListener(event -> addToDock(panel, panel.position));
        dockControls.add(dockButton);
        JButton dockToButton = new JButton("Dock to...");
        JPopupMenu dockMenu = createDockMenu(panel, false);
        dockToButton.addActionListener(event ->
                dockMenu.show(dockToButton, 0, dockToButton.getHeight()));
        dockControls.add(dockToButton);
        JButton returnButton = new JButton("\u00D7");
        returnButton.setToolTipText("Return this panel to the main window");
        returnButton.addActionListener(event -> addToDock(panel, panel.position));
        dockControls.add(returnButton);
        header.add(dockControls, BorderLayout.EAST);

        MouseAdapter floatingDrag = new MouseAdapter() {
            private Point startScreen;
            private Point startLocation;
            private boolean dragging;

            @Override
            public void mousePressed(MouseEvent event) {
                startScreen = event.getLocationOnScreen();
                startLocation = frame.getLocation();
                dragging = false;
            }

            @Override
            public void mouseDragged(MouseEvent event) {
                if (startScreen == null) {
                    return;
                }
                Point current = event.getLocationOnScreen();
                if (!dragging && startScreen.distance(current) > 5) {
                    dragging = true;
                }
                if (dragging) {
                    frame.setLocation(startLocation.x + current.x - startScreen.x,
                            startLocation.y + current.y - startScreen.y);
                }
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                if (dragging) {
                    Point screenPoint = event.getLocationOnScreen();
                    if (owner.isShowing() && owner.getBounds().contains(screenPoint)) {
                        finishDrag(panel, screenPoint);
                    }
                }
                startScreen = null;
                startLocation = null;
                dragging = false;
            }
        };
        header.addMouseListener(floatingDrag);
        header.addMouseMotionListener(floatingDrag);
        title.addMouseListener(floatingDrag);
        title.addMouseMotionListener(floatingDrag);

        floatingContents.add(header, BorderLayout.NORTH);
        floatingContents.add(panel.content, BorderLayout.CENTER);
        frame.setContentPane(floatingContents);
        frame.setResizable(true);
        Dimension size = panel.content.getPreferredSize();
        frame.setSize(Math.max(280, size.width + 24), Math.max(180, size.height + 48));
        frame.setMinimumSize(new Dimension(240, 150));
        if (location == null) {
            frame.setLocationRelativeTo(owner);
        } else {
            frame.setLocation(location.x - 12, location.y - 12);
        }
        frame.setVisible(true);
    }

    private void updateDockVisibility(Position position) {
        JTabbedPane tabs = docks.get(position);
        boolean wasVisible = tabs.isVisible();
        boolean visible = tabs.getTabCount() > 0;
        tabs.setVisible(visible);
        if (!visible) {
            switch (position) {
                case LEFT -> leftSplit.setDividerLocation(0);
                case RIGHT -> rightSplit.setDividerLocation(1.0);
                case TOP -> topSplit.setDividerLocation(0);
                case BOTTOM -> bottomSplit.setDividerLocation(1.0);
            }
        } else if (!wasVisible) {
            SwingUtilities.invokeLater(() -> restoreDockSize(position));
        }
        revalidate();
        repaint();
    }

    private void restoreDockSizes() {
        for (Position position : Position.values()) {
            if (docks.get(position).getTabCount() > 0) {
                restoreDockSize(position);
            }
        }
    }

    private void restoreDockSize(Position position) {
        switch (position) {
            case LEFT -> {
                if (leftSplit.getWidth() > 0) {
                    leftSplit.setDividerLocation(205);
                }
            }
            case RIGHT -> {
                if (rightSplit.getWidth() > 0) {
                    rightSplit.setDividerLocation(Math.max(0,
                            rightSplit.getWidth() - RIGHT_DOCK_WIDTH));
                }
            }
            case TOP -> {
                if (topSplit.getHeight() > 0) {
                    topSplit.setDividerLocation(78);
                }
            }
            case BOTTOM -> {
                if (bottomSplit.getHeight() > 0) {
                    bottomSplit.setDividerLocation(Math.max(0, bottomSplit.getHeight() - 88));
                }
            }
        }
    }

    private static final class DockPanel {
        private final String title;
        private final JComponent content;
        private Position position;
        private JFrame floatingFrame;
        private boolean visible = true;

        DockPanel(String title, JComponent content, Position position) {
            this.title = title;
            this.content = content;
            this.position = position;
        }
    }
}
