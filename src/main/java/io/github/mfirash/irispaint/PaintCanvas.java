package io.github.mfirash.irispaint;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.JPanel;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

final class PaintCanvas extends JPanel {
    private static final int WORKSPACE_MARGIN = 320;
    private static final double MIRROR_POSITION_GRID = 8.0;
    private static final Color WORKSPACE_BG = new Color(90, 90, 90);

    enum Tool {
        BRUSH, ERASER, BUCKET, SELECT, LASSO, PRIMITIVE, HAND, EYEDROPPER, PENCIL,
        PIXEL_ERASER
    }

    enum PrimitiveShape {
        LINE, SQUARE, ELLIPSE
    }

    enum LassoMode {
        SELECT, FILL
    }

    private enum TransformMode {
        MOVE, RESIZE, ROTATE
    }

    private enum Handle {
        NORTH_WEST, NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST
    }

    private final PaintDocument document;
    private Tool tool = Tool.BRUSH;
    private PrimitiveShape primitiveShape = PrimitiveShape.LINE;
    private LassoMode lassoMode = LassoMode.SELECT;
    private Color color = Color.BLACK;
    private int brushSize = 12;
    private Shape selection;
    private Shape selectionPreview;
    private BufferedImage selectionClipboard;
    private Shape clipboardSelection;
    private int clipboardX;
    private int clipboardY;
    private Shape primitivePreview;
    private Path2D lassoPath;
    private boolean mirrorEnabled;
    private boolean placingMirrorLine;
    private boolean settingMirrorLine;
    private Point2D.Double mirrorLineStart;
    private Point2D.Double mirrorLineEnd;
    private Point2D.Double mirrorPlacementStart;
    private Point2D.Double mirrorPreviewStart;
    private Point2D.Double mirrorPreviewEnd;
    private Point2D.Double mirrorRotationCenter;
    private double mirrorRotationHalfLength;
    private boolean rotatingMirrorLine;
    private boolean movingMirrorLine;
    private Point2D.Double mirrorMoveStart;
    private Point2D.Double mirrorMoveLineStart;
    private Point2D.Double mirrorMoveLineEnd;
    private PaintDocument.Snapshot editBefore;
    private List<BufferedImage> floatingSelections;
    private Shape transformSourceSelection;
    private Rectangle2D transformBounds;
    private AffineTransform selectionTransform = new AffineTransform();
    private TransformMode transformMode;
    private Handle transformHandle;
    private int startX;
    private int startY;
    private int lastX;
    private int lastY;
    private int transformStartX;
    private int transformStartY;
    private double handleStartX;
    private double handleStartY;
    private double handleOffsetX;
    private double handleOffsetY;
    private double anchorX;
    private double anchorY;
    private double rotationStartAngle;
    private boolean transformingSelection;
    private boolean selectionCopied;
    private boolean duplicatingSelection;
    private double zoom = 1.0;
    private transient Runnable zoomChanged = () -> { };
    private transient Consumer<Color> colorChanged = ignored -> { };
    private boolean panning;
    private Point panStart;
    private Point panViewStart;

    PaintCanvas(PaintDocument document) {
        this.document = document;
        mirrorLineStart = new Point2D.Double(document.getWidth() / 2.0, 0.0);
        mirrorLineEnd = new Point2D.Double(document.getWidth() / 2.0, document.getHeight());
        setBackground(WORKSPACE_BG);
        updatePreferredSize();
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                int x = toDocumentCoordinate(event.getX());
                int y = toDocumentCoordinate(event.getY());
                if (mirrorEnabled && !placingMirrorLine && nearMirrorRotationHandle(x, y)) {
                    beginMirrorRotation();
                } else if (mirrorEnabled && !placingMirrorLine && nearMirrorLine(x, y)) {
                    beginMirrorLineMove(x, y);
                } else if (!placingMirrorLine
                        && (SwingUtilities.isMiddleMouseButton(event) || tool == Tool.HAND)) {
                    beginPan(event);
                } else {
                    beginAction(event);
                }
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                if (panning) {
                    panning = false;
                    panStart = null;
                    panViewStart = null;
                    updateToolCursor();
                } else {
                    finishAction();
                }
            }
        });
        addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseDragged(MouseEvent event) {
                if (panning) {
                    continuePan(event);
                } else {
                    continueAction(event);
                }
            }

            @Override
            public void mouseMoved(MouseEvent event) {
                int x = toDocumentCoordinate(event.getX());
                int y = toDocumentCoordinate(event.getY());
                if (mirrorEnabled && nearMirrorRotationHandle(x, y)) {
                    setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
                } else if (mirrorEnabled && nearMirrorLine(x, y)) {
                    setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                } else if (isSelectionTool() && selection != null) {
                    updateSelectionCursor(x, y);
                } else {
                    updateToolCursor();
                }
            }
        });
        addMouseWheelListener(event -> {
            zoomAt(event.getPoint(), Math.pow(1.12, -event.getPreciseWheelRotation()));
            event.consume();
        });
    }

    private int toDocumentCoordinate(int componentCoordinate) {
        return (int) Math.floor(componentCoordinate / zoom) - WORKSPACE_MARGIN;
    }

    void setZoomChangedListener(Runnable listener) {
        zoomChanged = listener;
    }

    void setColorChangedListener(Consumer<Color> listener) {
        colorChanged = listener;
    }

    double getZoom() {
        return zoom;
    }

    void zoomIn() {
        zoomAtCenter(1.25);
    }

    void zoomOut() {
        zoomAtCenter(0.8);
    }

    void zoomToFit() {
        JViewport viewport = getViewport();
        if (viewport == null || viewport.getExtentSize().width <= 0
                || viewport.getExtentSize().height <= 0) {
            return;
        }
        double fit = Math.min((double) viewport.getExtentSize().width / document.getWidth(),
                (double) viewport.getExtentSize().height / document.getHeight());
        zoomAtCenter(fit / zoom);
    }

    void refreshDocumentSize() {
        updatePreferredSize();
    }

    Point toDocumentPoint(Point componentPoint) {
        int x = toDocumentCoordinate(componentPoint.x);
        int y = toDocumentCoordinate(componentPoint.y);
        if (x < 0 || x >= document.getWidth() || y < 0 || y >= document.getHeight()) {
            return null;
        }
        return new Point(x, y);
    }

    void importImage(BufferedImage image, Point center, boolean asNewLayer) {
        PaintDocument.Snapshot before = document.snapshot();
        if (asNewLayer) {
            document.addLayer();
        }
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setComposite(AlphaComposite.SrcOver);
        graphics.drawImage(image, center.x - image.getWidth() / 2,
                center.y - image.getHeight() / 2, null);
        graphics.dispose();
        document.commit(before);
        repaint();
    }

    void centerDocumentOriginInViewport() {
        JViewport viewport = getViewport();
        if (viewport == null) {
            return;
        }
        int docPixelW = (int) Math.round(document.getWidth() * zoom);
        int docPixelH = (int) Math.round(document.getHeight() * zoom);
        int originX = (int) Math.round(WORKSPACE_MARGIN * zoom);
        int originY = (int) Math.round(WORKSPACE_MARGIN * zoom);
        int extentW = viewport.getExtentSize().width;
        int extentH = viewport.getExtentSize().height;
        int viewX = extentW > 0 ? originX + (docPixelW - extentW) / 2 : originX;
        int viewY = extentH > 0 ? originY + (docPixelH - extentH) / 2 : originY;
        int maxX = Math.max(0, getPreferredSize().width - extentW);
        int maxY = Math.max(0, getPreferredSize().height - extentH);
        viewport.setViewPosition(new Point(Math.max(0, Math.min(maxX, viewX)),
                Math.max(0, Math.min(maxY, viewY))));
    }

    private void zoomAtCenter(double factor) {
        JViewport viewport = getViewport();
        if (viewport == null) {
            zoomAt(new Point(getWidth() / 2, getHeight() / 2), factor);
            return;
        }
        Point center = new Point(viewport.getExtentSize().width / 2,
                viewport.getExtentSize().height / 2);
        zoomAt(SwingUtilities.convertPoint(viewport, center, this), factor);
    }

    private void zoomAt(Point canvasPoint, double factor) {
        JViewport viewport = getViewport();
        Point viewportPoint = viewport == null ? canvasPoint
                : SwingUtilities.convertPoint(this, canvasPoint, viewport);
        Point viewPosition = viewport == null ? new Point()
                : viewport.getViewPosition();
        double documentX = (viewPosition.x + viewportPoint.x) / zoom - WORKSPACE_MARGIN;
        double documentY = (viewPosition.y + viewportPoint.y) / zoom - WORKSPACE_MARGIN;
        double maxZoom = (Integer.MAX_VALUE - 1.0)
                / Math.max(document.getWidth() + 2.0 * WORKSPACE_MARGIN,
                        document.getHeight() + 2.0 * WORKSPACE_MARGIN);
        double newZoom = Math.max(0.01, Math.min(maxZoom, zoom * factor));
        if (newZoom == zoom) {
            return;
        }
        zoom = newZoom;
        updatePreferredSize();
        if (viewport != null) {
            SwingUtilities.invokeLater(() -> {
                int x = (int) Math.round((documentX + WORKSPACE_MARGIN) * zoom
                        - viewportPoint.x);
                int y = (int) Math.round((documentY + WORKSPACE_MARGIN) * zoom
                        - viewportPoint.y);
                int maxX = Math.max(0, getWidth() - viewport.getExtentSize().width);
                int maxY = Math.max(0, getHeight() - viewport.getExtentSize().height);
                viewport.setViewPosition(new Point(Math.max(0, Math.min(maxX, x)),
                        Math.max(0, Math.min(maxY, y))));
            });
        }
        zoomChanged.run();
    }

    private void updatePreferredSize() {
        double maxZoom = (Integer.MAX_VALUE - 1.0)
                / Math.max(document.getWidth() + 2.0 * WORKSPACE_MARGIN,
                        document.getHeight() + 2.0 * WORKSPACE_MARGIN);
        if (zoom > maxZoom) {
            zoom = maxZoom;
            zoomChanged.run();
        }
        int width = Math.max(1, (int) Math.ceil(
                (document.getWidth() + 2.0 * WORKSPACE_MARGIN) * zoom));
        int height = Math.max(1, (int) Math.ceil(
                (document.getHeight() + 2.0 * WORKSPACE_MARGIN) * zoom));
        setPreferredSize(new Dimension(width, height));
        revalidate();
        repaint();
    }

    private JViewport getViewport() {
        return (JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, this);
    }

    private void beginPan(MouseEvent event) {
        JViewport viewport = getViewport();
        if (viewport == null) {
            return;
        }
        panning = true;
        panStart = SwingUtilities.convertPoint(this, event.getPoint(), viewport);
        panViewStart = new Point(viewport.getViewPosition());
        setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
    }

    private void updateToolCursor() {
        if (tool == Tool.HAND) {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        } else if (tool == Tool.SELECT || tool == Tool.LASSO || tool == Tool.PRIMITIVE
                || tool == Tool.EYEDROPPER || isPixelTool()) {
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        } else {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    private void continuePan(MouseEvent event) {
        JViewport viewport = getViewport();
        if (viewport == null || panStart == null || panViewStart == null) {
            return;
        }
        Point current = SwingUtilities.convertPoint(this, event.getPoint(), viewport);
        int targetX = panViewStart.x - (current.x - panStart.x);
        int targetY = panViewStart.y - (current.y - panStart.y);
        int maxX = Math.max(0, getPreferredSize().width - viewport.getExtentSize().width);
        int maxY = Math.max(0, getPreferredSize().height - viewport.getExtentSize().height);
        viewport.setViewPosition(new Point(
                Math.max(0, Math.min(maxX, targetX)),
                Math.max(0, Math.min(maxY, targetY))));
    }

    void setTool(Tool tool) {
        placingMirrorLine = false;
        settingMirrorLine = false;
        this.tool = tool;
        updateToolCursor();
    }

    void setMirrorEnabled(boolean enabled) {
        mirrorEnabled = enabled;
        repaint();
    }

    void beginMirrorLinePlacement() {
        placingMirrorLine = true;
        mirrorPreviewStart = null;
        mirrorPreviewEnd = null;
        setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        repaint();
    }

    void setPrimitiveShape(PrimitiveShape primitiveShape) {
        this.primitiveShape = primitiveShape;
    }

    void setLassoMode(LassoMode lassoMode) {
        this.lassoMode = lassoMode;
        setTool(Tool.LASSO);
    }

    void setColor(Color color) {
        this.color = color;
    }

    void copySelection() {
        if (selection == null) {
            return;
        }
        Rectangle bounds = selection.getBounds();
        if (bounds.width <= 0 || bounds.height <= 0) {
            return;
        }
        BufferedImage copy = new BufferedImage(bounds.width, bounds.height,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.setClip(AffineTransform.getTranslateInstance(-bounds.x, -bounds.y)
                .createTransformedShape(selection));
        graphics.drawImage(document.getActiveLayer().image, -bounds.x, -bounds.y, null);
        graphics.dispose();
        selectionClipboard = copy;
        clipboardSelection = AffineTransform.getTranslateInstance(-bounds.x, -bounds.y)
                .createTransformedShape(selection);
        clipboardX = bounds.x;
        clipboardY = bounds.y;
        selectionCopied = true;
    }

    void cutSelection() {
        if (selection == null) {
            return;
        }
        copySelection();
        clearSelectedPixels();
    }

    void deleteSelection() {
        if (selection != null) {
            clearSelectedPixels();
        }
    }

    private void clearSelectedPixels() {
        PaintDocument.Snapshot before = document.snapshot();
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setClip(selection);
        graphics.setComposite(AlphaComposite.Clear);
        graphics.fillRect(0, 0, document.getWidth(), document.getHeight());
        graphics.dispose();
        document.commit(before);
        selectionCopied = false;
        repaint();
    }

    void pasteSelection() {
        if (selectionClipboard == null || clipboardSelection == null) {
            return;
        }
        selectionCopied = false;
        PaintDocument.Snapshot before = document.snapshot();
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setClip(0, 0, document.getWidth(), document.getHeight());
        graphics.drawImage(selectionClipboard, clipboardX, clipboardY, null);
        graphics.dispose();
        document.commit(before);
        selection = AffineTransform.getTranslateInstance(clipboardX, clipboardY)
                .createTransformedShape(clipboardSelection);
        selectionPreview = null;
        repaint();
    }

    void setBrushSize(int brushSize) {
        this.brushSize = brushSize;
    }

    void clearSelection() {
        selection = null;
        selectionPreview = null;
        selectionCopied = false;
        repaint();
    }

    private void beginAction(MouseEvent event) {
        int documentX = toDocumentCoordinate(event.getX());
        int documentY = toDocumentCoordinate(event.getY());
        if (placingMirrorLine) {
            int x = clampX(documentX);
            int y = clampY(documentY);
            mirrorPlacementStart = new Point2D.Double(x, y);
            mirrorPreviewStart = new Point2D.Double(x, y);
            mirrorPreviewEnd = new Point2D.Double(x, y);
            settingMirrorLine = true;
            repaint();
            return;
        }
        if (tool == Tool.EYEDROPPER) {
            if (documentX >= 0 && documentX < document.getWidth()
                    && documentY >= 0 && documentY < document.getHeight()) {
                color = new Color(document.compositeImage().getRGB(documentX, documentY));
                colorChanged.accept(color);
            }
            return;
        }
        if (tool != Tool.SELECT && tool != Tool.LASSO) {
            selectionCopied = false;
        }
        int x = clampX(documentX);
        int y = clampY(documentY);
        startX = lastX = x;
        startY = lastY = y;
        selectionPreview = null;

        if (isDrawingTool()) {
            editBefore = document.snapshot();
            drawSegment(x, y, x, y);
        } else if (tool == Tool.BUCKET) {
            editBefore = document.snapshot();
            bucketFill(x, y);
            if (mirrorEnabled) {
                Point2D mirrored = mirrorTransform().transform(
                        new Point2D.Double(x + 0.5, y + 0.5), null);
                int mirroredX = (int) Math.floor(mirrored.getX());
                int mirroredY = (int) Math.floor(mirrored.getY());
                if (mirroredX >= 0 && mirroredX < document.getWidth()
                        && mirroredY >= 0 && mirroredY < document.getHeight()
                        && (mirroredX != x || mirroredY != y)) {
                    bucketFill(mirroredX, mirroredY);
                }
            }
            document.commit(editBefore);
            editBefore = null;
        } else if (isPrimitiveTool()) {
            editBefore = document.snapshot();
            primitivePreview = createPrimitive(x, y);
        } else if (tool == Tool.LASSO && lassoMode == LassoMode.FILL) {
            selectionCopied = false;
            editBefore = document.snapshot();
            beginLasso(x, y);
        } else if (isSelectionTool() && selection != null) {
            Handle handle = handleAt(x, y);
            if (nearRotationHandle(x, y)) {
                beginSelectionTransform(x, y, TransformMode.ROTATE, null);
            } else if (handle != null) {
                beginSelectionTransform(x, y, TransformMode.RESIZE, handle);
            } else if (selection.contains(x + 0.5, y + 0.5)) {
                beginSelectionTransform(x, y, TransformMode.MOVE, null);
            } else if (tool == Tool.LASSO) {
                selectionCopied = false;
                beginLasso(x, y);
            } else {
                selectionCopied = false;
                selectionPreview = new Rectangle(x, y, 0, 0);
            }
        } else if (tool == Tool.LASSO) {
            selectionCopied = false;
            beginLasso(x, y);
        } else {
            selectionCopied = false;
            selectionPreview = new Rectangle(x, y, 0, 0);
        }
        repaint();
    }

    private void beginLasso(int x, int y) {
        lassoPath = new Path2D.Double();
        lassoPath.moveTo(x, y);
        selectionPreview = lassoPath;
    }

    private void beginSelectionTransform(int x, int y, TransformMode mode, Handle handle) {
        editBefore = document.snapshot();
        duplicatingSelection = selectionCopied;
        selectionCopied = false;
        floatingSelections = new ArrayList<>();
        int activeLayerIndex = document.getActiveLayerIndex();
        for (int i = 0; i < document.getLayers().size(); i++) {
            Layer layer = document.getLayers().get(i);
            if (duplicatingSelection && i != activeLayerIndex) {
                floatingSelections.add(null);
                continue;
            }
            if (layer.opacity == 0.0f) {
                floatingSelections.add(null);
                continue;
            }
            BufferedImage floating = new BufferedImage(document.getWidth(), document.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D copyGraphics = floating.createGraphics();
            copyGraphics.setClip(selection);
            copyGraphics.drawImage(layer.image, 0, 0, null);
            copyGraphics.dispose();

            if (!duplicatingSelection) {
                Graphics2D clearGraphics = layer.image.createGraphics();
                clearGraphics.setClip(selection);
                clearGraphics.setComposite(AlphaComposite.Clear);
                clearGraphics.fillRect(0, 0, document.getWidth(), document.getHeight());
                clearGraphics.dispose();
            }
            floatingSelections.add(floating);
        }

        transformSourceSelection = selection;
        transformBounds = selection.getBounds2D();
        selectionTransform = new AffineTransform();
        transformMode = mode;
        transformHandle = handle;
        transformStartX = x;
        transformStartY = y;
        if (mode == TransformMode.ROTATE) {
            rotationStartAngle = Math.atan2(y - transformBounds.getCenterY(),
                    x - transformBounds.getCenterX());
        } else if (mode == TransformMode.RESIZE) {
            Point2D handlePoint = handlePoint(transformBounds, handle);
            Point2D anchorPoint = oppositeHandlePoint(transformBounds, handle);
            handleStartX = handlePoint.getX();
            handleStartY = handlePoint.getY();
            handleOffsetX = x - handleStartX;
            handleOffsetY = y - handleStartY;
            anchorX = anchorPoint.getX();
            anchorY = anchorPoint.getY();
        }
        transformingSelection = true;
    }

    private void continueAction(MouseEvent event) {
        int x = clampX(toDocumentCoordinate(event.getX()));
        int y = clampY(toDocumentCoordinate(event.getY()));
        if (movingMirrorLine) {
            updateMirrorLineMove(x, y);
        } else if (rotatingMirrorLine) {
            updateMirrorRotation(x, y);
        } else if (settingMirrorLine) {
            updateMirrorLinePreview(mirrorPlacementStart,
                    new Point2D.Double(x, y));
        } else if (editBefore != null && !transformingSelection
                && isDrawingTool()) {
            drawSegment(lastX, lastY, x, y);
            lastX = x;
            lastY = y;
        } else if (editBefore != null && !transformingSelection
                && isPrimitiveTool()) {
            primitivePreview = createPrimitive(x, y);
        } else if (transformingSelection) {
            updateSelectionTransform(x, y);
        } else if (tool == Tool.LASSO && lassoPath != null) {
            lassoPath.lineTo(x, y);
            selectionPreview = lassoPath;
        } else if (tool == Tool.SELECT && selectionPreview != null) {
            selectionPreview = new Rectangle(Math.min(startX, x), Math.min(startY, y),
                    Math.abs(x - startX), Math.abs(y - startY));
        }
        repaint();
    }

    private void finishAction() {
        if (movingMirrorLine) {
            movingMirrorLine = false;
            mirrorMoveStart = null;
            mirrorMoveLineStart = null;
            mirrorMoveLineEnd = null;
            updateToolCursor();
        } else if (rotatingMirrorLine) {
            rotatingMirrorLine = false;
            mirrorRotationCenter = null;
            updateToolCursor();
        } else if (settingMirrorLine) {
            if (mirrorPreviewStart.distance(mirrorPreviewEnd) >= 1.0) {
                mirrorLineStart = mirrorPreviewStart;
                mirrorLineEnd = mirrorPreviewEnd;
            }
            mirrorPreviewStart = null;
            mirrorPreviewEnd = null;
            mirrorPlacementStart = null;
            settingMirrorLine = false;
            placingMirrorLine = false;
            updateToolCursor();
        } else if (transformingSelection) {
            boolean changed = !duplicatingSelection || !selectionTransform.isIdentity();
            List<Layer> layers = document.getLayers();
            for (int i = 0; i < floatingSelections.size(); i++) {
                BufferedImage floating = floatingSelections.get(i);
                if (floating != null && changed) {
                    Graphics2D graphics = layers.get(i).image.createGraphics();
                    graphics.setComposite(AlphaComposite.SrcOver);
                    graphics.setClip(0, 0, document.getWidth(), document.getHeight());
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                    graphics.drawImage(floating, selectionTransform, null);
                    graphics.dispose();
                }
            }
            selection = selectionTransform.createTransformedShape(transformSourceSelection);
            floatingSelections = null;
            transformSourceSelection = null;
            transformingSelection = false;
            transformMode = null;
            transformHandle = null;
            if (changed) {
                document.commit(editBefore);
            }
            editBefore = null;
            duplicatingSelection = false;
        } else if (primitivePreview != null) {
            drawPrimitive(primitivePreview);
            document.commit(editBefore);
            editBefore = null;
            primitivePreview = null;
        } else if (tool == Tool.LASSO && lassoMode == LassoMode.FILL && lassoPath != null) {
            lassoPath.closePath();
            Rectangle bounds = lassoPath.getBounds();
            if (bounds.width > 0 && bounds.height > 0) {
                fillLassoPath(lassoPath);
                document.commit(editBefore);
            }
            editBefore = null;
            selectionPreview = null;
            lassoPath = null;
        } else if (editBefore != null) {
            document.commit(editBefore);
            editBefore = null;
        } else if (selectionPreview != null) {
            if (tool == Tool.LASSO && lassoPath != null) {
                lassoPath.closePath();
                selection = lassoPath;
            } else {
                selection = selectionPreview;
            }
            if (selection.getBounds().width == 0 || selection.getBounds().height == 0) {
                selection = null;
            }
            selectionPreview = null;
            lassoPath = null;
        }
        repaint();
    }

    private void fillLassoPath(Shape path) {
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setClip(0, 0, document.getWidth(), document.getHeight());
        graphics.setComposite(AlphaComposite.SrcOver);
        graphics.setColor(color);
        drawWithMirror(graphics, target -> target.fill(path));
        graphics.dispose();
    }

    private void updateSelectionTransform(int x, int y) {
        switch (transformMode) {
            case MOVE:
                selectionTransform = AffineTransform.getTranslateInstance(
                        x - transformStartX, y - transformStartY);
                break;
            case ROTATE:
                double angle = Math.atan2(y - transformBounds.getCenterY(),
                        x - transformBounds.getCenterX()) - rotationStartAngle;
                selectionTransform = AffineTransform.getRotateInstance(angle,
                        transformBounds.getCenterX(), transformBounds.getCenterY());
                break;
            case RESIZE:
                selectionTransform = resizeTransform(x, y);
                break;
        }
        selection = selectionTransform.createTransformedShape(transformSourceSelection);
    }

    private AffineTransform resizeTransform(int x, int y) {
        boolean horizontal = transformHandle == Handle.NORTH_WEST
                || transformHandle == Handle.NORTH_EAST || transformHandle == Handle.EAST
                || transformHandle == Handle.SOUTH_EAST || transformHandle == Handle.SOUTH_WEST
                || transformHandle == Handle.WEST;
        boolean vertical = transformHandle == Handle.NORTH_WEST || transformHandle == Handle.NORTH
                || transformHandle == Handle.NORTH_EAST || transformHandle == Handle.SOUTH_EAST
                || transformHandle == Handle.SOUTH || transformHandle == Handle.SOUTH_WEST;
        double scaleX = 1.0;
        double scaleY = 1.0;
        if (horizontal) {
            double initial = handleStartX - anchorX;
            double current = x - handleOffsetX - anchorX;
            scaleX = scaleWithMinimum(current, initial);
        }
        if (vertical) {
            double initial = handleStartY - anchorY;
            double current = y - handleOffsetY - anchorY;
            scaleY = scaleWithMinimum(current, initial);
        }
        AffineTransform transform = new AffineTransform();
        transform.translate(anchorX, anchorY);
        transform.scale(scaleX, scaleY);
        transform.translate(-anchorX, -anchorY);
        return transform;
    }

    private double scaleWithMinimum(double current, double initial) {
        double minimum = 1.0 / Math.max(1.0, Math.abs(initial));
        if (Math.abs(current) < minimum * Math.abs(initial)) {
            current = Math.copySign(minimum * Math.abs(initial), current == 0 ? 1 : current);
        }
        return current / initial;
    }

    private boolean isSelectionTool() {
        return tool == Tool.SELECT || tool == Tool.LASSO;
    }

    private boolean nearRotationHandle(double x, double y) {
        if (selection == null) {
            return false;
        }
        Rectangle2D bounds = selection.getBounds2D();
        double handleX = bounds.getCenterX();
        double handleY = bounds.getMinY() - 24;
        return Point2D.distance(x, y, handleX, handleY) <= 8;
    }

    private Handle handleAt(double x, double y) {
        if (selection == null) {
            return null;
        }
        Rectangle2D bounds = selection.getBounds2D();
        for (Handle handle : Handle.values()) {
            Point2D point = handlePoint(bounds, handle);
            if (Math.abs(point.getX() - x) <= 6 && Math.abs(point.getY() - y) <= 6) {
                return handle;
            }
        }
        return null;
    }

    private Point2D handlePoint(Rectangle2D bounds, Handle handle) {
        double centerX = bounds.getCenterX();
        double centerY = bounds.getCenterY();
        switch (handle) {
            case NORTH_WEST: return new Point2D.Double(bounds.getMinX(), bounds.getMinY());
            case NORTH: return new Point2D.Double(centerX, bounds.getMinY());
            case NORTH_EAST: return new Point2D.Double(bounds.getMaxX(), bounds.getMinY());
            case EAST: return new Point2D.Double(bounds.getMaxX(), centerY);
            case SOUTH_EAST: return new Point2D.Double(bounds.getMaxX(), bounds.getMaxY());
            case SOUTH: return new Point2D.Double(centerX, bounds.getMaxY());
            case SOUTH_WEST: return new Point2D.Double(bounds.getMinX(), bounds.getMaxY());
            default: return new Point2D.Double(bounds.getMinX(), centerY);
        }
    }

    private Point2D oppositeHandlePoint(Rectangle2D bounds, Handle handle) {
        Handle opposite;
        switch (handle) {
            case NORTH_WEST: opposite = Handle.SOUTH_EAST; break;
            case NORTH: opposite = Handle.SOUTH; break;
            case NORTH_EAST: opposite = Handle.SOUTH_WEST; break;
            case EAST: opposite = Handle.WEST; break;
            case SOUTH_EAST: opposite = Handle.NORTH_WEST; break;
            case SOUTH: opposite = Handle.NORTH; break;
            case SOUTH_WEST: opposite = Handle.NORTH_EAST; break;
            default: opposite = Handle.EAST; break;
        }
        return handlePoint(bounds, opposite);
    }

    private void updateSelectionCursor(int x, int y) {
        if (!isSelectionTool() || selection == null) {
            return;
        }
        if (nearRotationHandle(x, y)) {
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            return;
        }
        Handle handle = handleAt(x, y);
        if (handle != null) {
            int cursor;
            switch (handle) {
                case NORTH:
                case SOUTH: cursor = Cursor.N_RESIZE_CURSOR; break;
                case EAST:
                case WEST: cursor = Cursor.E_RESIZE_CURSOR; break;
                case NORTH_EAST:
                case SOUTH_WEST: cursor = Cursor.NE_RESIZE_CURSOR; break;
                default: cursor = Cursor.NW_RESIZE_CURSOR; break;
            }
            setCursor(Cursor.getPredefinedCursor(cursor));
        } else if (selection.contains(x + 0.5, y + 0.5)) {
            setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        } else {
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        }
    }

    private Point2D mirrorLineCenter() {
        return new Point2D.Double((mirrorLineStart.x + mirrorLineEnd.x) / 2.0,
                (mirrorLineStart.y + mirrorLineEnd.y) / 2.0);
    }

    private Point2D mirrorRotationHandle() {
        double dx = mirrorLineEnd.x - mirrorLineStart.x;
        double dy = mirrorLineEnd.y - mirrorLineStart.y;
        double length = Math.hypot(dx, dy);
        Point2D center = mirrorLineCenter();
        return new Point2D.Double(center.getX() - dy / length * 24.0,
                center.getY() + dx / length * 24.0);
    }

    private boolean nearMirrorRotationHandle(double x, double y) {
        double dx = mirrorLineEnd.x - mirrorLineStart.x;
        double dy = mirrorLineEnd.y - mirrorLineStart.y;
        if (Math.hypot(dx, dy) < 1.0) {
            return false;
        }
        Point2D handle = mirrorRotationHandle();
        return Point2D.distance(x, y, handle.getX(), handle.getY()) <= 10.0;
    }

    private boolean nearMirrorLine(double x, double y) {
        return Line2D.ptSegDist(mirrorLineStart.x, mirrorLineStart.y,
                mirrorLineEnd.x, mirrorLineEnd.y, x, y) <= 8.0;
    }

    private void beginMirrorLineMove(int x, int y) {
        movingMirrorLine = true;
        mirrorMoveStart = new Point2D.Double(x, y);
        mirrorMoveLineStart = new Point2D.Double(mirrorLineStart.x, mirrorLineStart.y);
        mirrorMoveLineEnd = new Point2D.Double(mirrorLineEnd.x, mirrorLineEnd.y);
    }

    private void updateMirrorLineMove(int x, int y) {
        double centerX = (mirrorMoveLineStart.x + mirrorMoveLineEnd.x) / 2.0;
        double centerY = (mirrorMoveLineStart.y + mirrorMoveLineEnd.y) / 2.0;
        double targetX = centerX + x - mirrorMoveStart.x;
        double targetY = centerY + y - mirrorMoveStart.y;
        double dx = Math.round(targetX / MIRROR_POSITION_GRID) * MIRROR_POSITION_GRID
                - centerX;
        double dy = Math.round(targetY / MIRROR_POSITION_GRID) * MIRROR_POSITION_GRID
                - centerY;
        mirrorLineStart = new Point2D.Double(mirrorMoveLineStart.x + dx,
                mirrorMoveLineStart.y + dy);
        mirrorLineEnd = new Point2D.Double(mirrorMoveLineEnd.x + dx,
                mirrorMoveLineEnd.y + dy);
    }

    private void beginMirrorRotation() {
        mirrorRotationCenter = new Point2D.Double(
                (mirrorLineStart.x + mirrorLineEnd.x) / 2.0,
                (mirrorLineStart.y + mirrorLineEnd.y) / 2.0);
        mirrorRotationHalfLength = Point2D.distance(mirrorLineStart.x, mirrorLineStart.y,
                mirrorLineEnd.x, mirrorLineEnd.y) / 2.0;
        rotatingMirrorLine = true;
        setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
    }

    private void updateMirrorRotation(int x, int y) {
        double handleAngle = Math.atan2(y - mirrorRotationCenter.y,
                x - mirrorRotationCenter.x);
        double angle = snapMirrorAngle(handleAngle - Math.PI / 2.0);
        double dx = Math.cos(angle) * mirrorRotationHalfLength;
        double dy = Math.sin(angle) * mirrorRotationHalfLength;
        mirrorLineStart = new Point2D.Double(mirrorRotationCenter.x - dx,
                mirrorRotationCenter.y - dy);
        mirrorLineEnd = new Point2D.Double(mirrorRotationCenter.x + dx,
                mirrorRotationCenter.y + dy);
    }

    private void updateMirrorLinePreview(Point2D start, Point2D end) {
        double dx = end.getX() - start.getX();
        double dy = end.getY() - start.getY();
        double length = Math.hypot(dx, dy);
        if (length < 1.0) {
            mirrorPreviewStart = new Point2D.Double(start.getX(), start.getY());
            mirrorPreviewEnd = new Point2D.Double(end.getX(), end.getY());
            return;
        }
        double angle = snapMirrorAngle(Math.atan2(dy, dx));
        double centerX = Math.round((start.getX() + end.getX()) / 2.0
                / MIRROR_POSITION_GRID) * MIRROR_POSITION_GRID;
        double centerY = Math.round((start.getY() + end.getY()) / 2.0
                / MIRROR_POSITION_GRID) * MIRROR_POSITION_GRID;
        double halfDx = length / 2.0 * Math.cos(angle);
        double halfDy = length / 2.0 * Math.sin(angle);
        mirrorPreviewStart = new Point2D.Double(centerX - halfDx, centerY - halfDy);
        mirrorPreviewEnd = new Point2D.Double(centerX + halfDx, centerY + halfDy);
    }

    private double snapMirrorAngle(double angle) {
        double step = Math.PI / 12.0;
        return Math.round(angle / step) * step;
    }

    private AffineTransform mirrorTransform() {
        double dx = mirrorLineEnd.x - mirrorLineStart.x;
        double dy = mirrorLineEnd.y - mirrorLineStart.y;
        double length = Math.hypot(dx, dy);
        if (length < 1.0) {
            return new AffineTransform();
        }
        double normalX = -dy / length;
        double normalY = dx / length;
        double offset = normalX * mirrorLineStart.x + normalY * mirrorLineStart.y;
        return new AffineTransform(
                1.0 - 2.0 * normalX * normalX,
                -2.0 * normalX * normalY,
                -2.0 * normalX * normalY,
                1.0 - 2.0 * normalY * normalY,
                2.0 * offset * normalX,
                2.0 * offset * normalY);
    }

    private void drawWithMirror(Graphics2D graphics, Consumer<Graphics2D> drawOperation) {
        Graphics2D original = (Graphics2D) graphics.create();
        if (selection != null) {
            original.clip(selection);
        }
        drawOperation.accept(original);
        original.dispose();

        if (!mirrorEnabled) {
            return;
        }
        AffineTransform reflection = mirrorTransform();
        Graphics2D mirrored = (Graphics2D) graphics.create();
        mirrored.transform(reflection);
        if (selection != null) {
            mirrored.clip(reflection.createTransformedShape(selection));
        }
        drawOperation.accept(mirrored);
        mirrored.dispose();
    }

    private Shape createPrimitive(int x, int y) {
        if (primitiveShape == PrimitiveShape.LINE) {
            return new Line2D.Double(startX, startY, x, y);
        }
        int left = Math.min(startX, x);
        int top = Math.min(startY, y);
        int width = Math.abs(x - startX);
        int height = Math.abs(y - startY);
        if (primitiveShape == PrimitiveShape.ELLIPSE) {
            return new Ellipse2D.Double(left, top, width, height);
        }
        int side = Math.max(Math.abs(x - startX), Math.abs(y - startY));
        int squareLeft = x < startX ? startX - side : startX;
        int squareTop = y < startY ? startY - side : startY;
        return new Rectangle2D.Double(squareLeft, squareTop, side, side);
    }

    private boolean isPrimitiveTool() {
        return tool == Tool.PRIMITIVE;
    }

    private boolean isDrawingTool() {
        return tool == Tool.BRUSH || tool == Tool.ERASER || isPixelTool();
    }

    private boolean isPixelTool() {
        return tool == Tool.PENCIL || tool == Tool.PIXEL_ERASER;
    }

    private boolean isEraserTool() {
        return tool == Tool.ERASER || tool == Tool.PIXEL_ERASER;
    }

    private void drawPrimitive(Shape shape) {
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setClip(0, 0, document.getWidth(), document.getHeight());
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setStroke(new BasicStroke(brushSize, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        graphics.setColor(color);
        drawWithMirror(graphics, target -> target.draw(shape));
        graphics.dispose();
    }

    private void drawSegment(int x1, int y1, int x2, int y2) {
        Graphics2D graphics = document.getActiveLayer().image.createGraphics();
        graphics.setClip(0, 0, document.getWidth(), document.getHeight());
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                isPixelTool() ? RenderingHints.VALUE_ANTIALIAS_OFF
                        : RenderingHints.VALUE_ANTIALIAS_ON);
        int cap = isPixelTool() ? BasicStroke.CAP_SQUARE : BasicStroke.CAP_ROUND;
        int join = isPixelTool() ? BasicStroke.JOIN_MITER : BasicStroke.JOIN_ROUND;
        int strokeSize = isPixelTool() ? 1 : brushSize;
        graphics.setStroke(new BasicStroke(strokeSize, cap, join));
        drawWithMirror(graphics, target -> {
            if (isEraserTool()) {
                target.setComposite(AlphaComposite.Clear);
            } else {
                target.setComposite(AlphaComposite.SrcOver);
                target.setColor(color);
            }
            target.drawLine(x1, y1, x2, y2);
            if (x1 == x2 && y1 == y2) {
                if (isPixelTool()) {
                    target.fillRect(x1, y1, 1, 1);
                } else {
                    target.fill(new Ellipse2D.Double(x1 - brushSize / 2.0,
                            y1 - brushSize / 2.0, brushSize, brushSize));
                }
            }
        });
        graphics.dispose();
        repaint();
    }

    private void bucketFill(int startX, int startY) {
        if (!insideSelection(startX, startY)) {
            return;
        }
        BufferedImage image = document.getActiveLayer().image;
        int width = image.getWidth();
        int height = image.getHeight();
        int target = image.getRGB(startX, startY);
        int replacement = color.getRGB();
        if (target == replacement) {
            return;
        }

        int[] queue = new int[width * height];
        boolean[] visited = new boolean[width * height];
        int head = 0;
        int tail = 0;
        int start = startY * width + startX;
        queue[tail++] = start;
        visited[start] = true;
        while (head < tail) {
            int index = queue[head++];
            int x = index % width;
            int y = index / width;
            if (!similar(image.getRGB(x, y), target)) {
                continue;
            }
            image.setRGB(x, y, replacement);
            if (x > 0) tail = enqueue(index - 1, tail, queue, visited);
            if (x + 1 < width) tail = enqueue(index + 1, tail, queue, visited);
            if (y > 0) tail = enqueue(index - width, tail, queue, visited);
            if (y + 1 < height) tail = enqueue(index + width, tail, queue, visited);
        }
        repaint();
    }

    private int enqueue(int index, int tail, int[] queue, boolean[] visited) {
        int x = index % document.getWidth();
        int y = index / document.getWidth();
        if (!visited[index] && insideSelection(x, y)) {
            visited[index] = true;
            queue[tail++] = index;
        }
        return tail;
    }

    private boolean insideSelection(int x, int y) {
        return selection == null || selection.contains(x + 0.5, y + 0.5);
    }

    private boolean similar(int first, int second) {
        return Math.abs(((first >>> 24) & 255) - ((second >>> 24) & 255)) <= 12
                && Math.abs(((first >>> 16) & 255) - ((second >>> 16) & 255)) <= 12
                && Math.abs(((first >>> 8) & 255) - ((second >>> 8) & 255)) <= 12
                && Math.abs((first & 255) - (second & 255)) <= 12;
    }

    private int clampX(int x) {
        return Math.max(0, Math.min(document.getWidth() - 1, x));
    }

    private int clampY(int y) {
        return Math.max(0, Math.min(document.getHeight() - 1, y));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.scale(zoom, zoom);
        g.translate(WORKSPACE_MARGIN, WORKSPACE_MARGIN);

        int docW = document.getWidth();
        int docH = document.getHeight();
        int tile = 16;

        Graphics2D canvasArea = (Graphics2D) g.create();
        canvasArea.clipRect(0, 0, docW, docH);
        Rectangle clip = canvasArea.getClipBounds();
        if (clip == null || clip.isEmpty()) {
            clip = new Rectangle(0, 0, docW, docH);
        }
        int startTileX = Math.max(0, Math.floorDiv(clip.x, tile) * tile);
        int startTileY = Math.max(0, Math.floorDiv(clip.y, tile) * tile);
        int endTileX = Math.min(docW, clip.x + clip.width + tile);
        int endTileY = Math.min(docH, clip.y + clip.height + tile);
        for (int y = startTileY; y < endTileY; y += tile) {
            for (int x = startTileX; x < endTileX; x += tile) {
                canvasArea.setColor(((x / tile + y / tile) & 1) == 0
                        ? new Color(238, 238, 238) : new Color(205, 205, 205));
                canvasArea.fillRect(x, y, tile, tile);
            }
        }
        for (Layer layer : document.getLayers()) {
            canvasArea.setComposite(AlphaComposite.getInstance(
                    AlphaComposite.SRC_OVER, layer.opacity));
            canvasArea.drawImage(layer.image, 0, 0, null);
        }
        if (transformingSelection && floatingSelections != null) {
            List<Layer> layers = document.getLayers();
            for (int i = 0; i < floatingSelections.size(); i++) {
                BufferedImage floating = floatingSelections.get(i);
                if (floating != null
                        && (!duplicatingSelection || !selectionTransform.isIdentity())) {
                    canvasArea.setComposite(AlphaComposite.getInstance(
                            AlphaComposite.SRC_OVER, layers.get(i).opacity));
                    canvasArea.drawImage(floating, selectionTransform, null);
                }
            }
        }
        canvasArea.setComposite(AlphaComposite.SrcOver);
        if (primitivePreview != null) {
            Graphics2D preview = (Graphics2D) canvasArea.create();
            preview.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            preview.setStroke(new BasicStroke(brushSize, BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND));
            preview.setColor(color);
            drawWithMirror(preview, target -> target.draw(primitivePreview));
            preview.dispose();
        }
        canvasArea.dispose();

        if (mirrorEnabled || placingMirrorLine || settingMirrorLine) {
            Point2D start = settingMirrorLine ? mirrorPreviewStart : mirrorLineStart;
            Point2D end = settingMirrorLine ? mirrorPreviewEnd : mirrorLineEnd;
            g.setColor(new Color(0, 170, 230));
            g.setStroke(new BasicStroke((float) (1.5 / zoom), BasicStroke.CAP_BUTT,
                    BasicStroke.JOIN_ROUND, 10.0f,
                    new float[]{(float) (7.0 / zoom), (float) (4.0 / zoom)}, 0.0f));
            g.draw(new Line2D.Double(start, end));
            if (mirrorEnabled && !placingMirrorLine && !settingMirrorLine) {
                Point2D center = mirrorLineCenter();
                Point2D handle = mirrorRotationHandle();
                g.setStroke(new BasicStroke((float) (1.0 / zoom)));
                g.setColor(Color.WHITE);
                g.draw(new Line2D.Double(center, handle));
                double handleRadius = 7.0 / zoom;
                Ellipse2D rotationHandle = new Ellipse2D.Double(
                        handle.getX() - handleRadius, handle.getY() - handleRadius,
                        handleRadius * 2.0, handleRadius * 2.0);
                g.setColor(new Color(30, 120, 190));
                g.fill(rotationHandle);
                g.setColor(Color.WHITE);
                g.draw(rotationHandle);
            }
        }

        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke((float) (1.0 / zoom)));
        g.drawRect(0, 0, docW, docH);

        Shape outline = selectionPreview != null ? selectionPreview : selection;
        if (outline != null) {
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke((float) (1.0 / zoom), BasicStroke.CAP_BUTT,
                    BasicStroke.JOIN_ROUND, 10.0f, new float[]{5.0f, 5.0f}, 0.0f));
            g.draw(outline);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke((float) (1.0 / zoom), BasicStroke.CAP_BUTT,
                    BasicStroke.JOIN_ROUND, 10.0f, new float[]{5.0f, 5.0f}, 5.0f));
            g.draw(outline);
            if (mirrorEnabled && tool == Tool.LASSO && lassoMode == LassoMode.FILL
                    && selectionPreview != null) {
                Shape mirroredOutline = mirrorTransform().createTransformedShape(outline);
                g.setColor(Color.WHITE);
                g.draw(mirroredOutline);
                g.setColor(Color.BLACK);
                g.draw(mirroredOutline);
            }
            if (selectionPreview == null && isSelectionTool()) {
                drawSelectionHandles(g, selection.getBounds2D());
            }
        }
        g.dispose();
    }

    private void drawSelectionHandles(Graphics2D graphics, Rectangle2D bounds) {
        graphics.setStroke(new BasicStroke(1.0f));
        graphics.setColor(Color.BLACK);
        graphics.draw(bounds);
        graphics.setColor(Color.WHITE);
        graphics.draw(new Line2D.Double(bounds.getCenterX(), bounds.getMinY(),
                bounds.getCenterX(), bounds.getMinY() - 24));

        for (Handle handle : Handle.values()) {
            Point2D point = handlePoint(bounds, handle);
            Rectangle2D handleBounds = new Rectangle2D.Double(point.getX() - 4,
                    point.getY() - 4, 8, 8);
            graphics.setColor(Color.WHITE);
            graphics.fill(handleBounds);
            graphics.setColor(Color.BLACK);
            graphics.draw(handleBounds);
        }

        Ellipse2D rotationHandle = new Ellipse2D.Double(bounds.getCenterX() - 5,
                bounds.getMinY() - 29, 10, 10);
        graphics.setColor(Color.WHITE);
        graphics.fill(rotationHandle);
        graphics.setColor(Color.BLACK);
        graphics.draw(rotationHandle);
    }
}