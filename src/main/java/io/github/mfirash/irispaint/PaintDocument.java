package io.github.mfirash.irispaint;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class PaintDocument {
    static final int WIDTH = 1000;
    static final int HEIGHT = 700;
    static final int MAX_DIMENSION = 32768;
    static final long MAX_PIXELS = 16_777_216L;
    private static final int HISTORY_LIMIT = 30;
    private static final long HISTORY_PIXEL_BUDGET = 21_000_000L;

    private final List<Layer> layers = new ArrayList<>();
    private final ArrayDeque<Snapshot> undoStack = new ArrayDeque<>();
    private final ArrayDeque<Snapshot> redoStack = new ArrayDeque<>();
    private int width = WIDTH;
    private int height = HEIGHT;
    private int activeLayer;

    PaintDocument() {
        reset(WIDTH, HEIGHT);
    }

    static void validateDimensions(int width, int height) {
        if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION
                || (long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("Canvas size must be between 1 and "
                    + MAX_DIMENSION + " per side and at most " + MAX_PIXELS + " total pixels.");
        }
    }

    void reset(int newWidth, int newHeight) {
        validateDimensions(newWidth, newHeight);
        layers.clear();
        layers.add(new Layer("Layer 1",
                new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB), 1.0f));
        this.width = newWidth;
        this.height = newHeight;
        this.activeLayer = 0;
        undoStack.clear();
        redoStack.clear();
    }

    void resizeCanvas(int newWidth, int newHeight) {
        validateDimensions(newWidth, newHeight);
        if (newWidth == width && newHeight == height) {
            return;
        }
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            BufferedImage resized = new BufferedImage(newWidth, newHeight,
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = resized.createGraphics();
            graphics.drawImage(layer.image, 0, 0, null);
            graphics.dispose();
            layers.set(i, new Layer(layer.name, resized, layer.opacity));
        }
        this.width = newWidth;
        this.height = newHeight;
        activeLayer = Math.max(0, Math.min(activeLayer, layers.size() - 1));
    }

    List<Layer> getLayers() {
        return Collections.unmodifiableList(layers);
    }

    Layer getActiveLayer() {
        return layers.get(activeLayer);
    }

    int getActiveLayerIndex() {
        return activeLayer;
    }

    int getWidth() {
        return width;
    }

    int getHeight() {
        return height;
    }

    void setActiveLayer(int index) {
        if (index >= 0 && index < layers.size()) {
            activeLayer = index;
        }
    }

    void replaceLayers(List<Layer> replacement, int selectedLayer, int width, int height) {
        if (replacement == null || replacement.isEmpty() || selectedLayer < 0
                || selectedLayer >= replacement.size()) {
            throw new IllegalArgumentException("Invalid layer data.");
        }
        validateDimensions(width, height);
        for (Layer layer : replacement) {
            if (layer.image.getWidth() != width || layer.image.getHeight() != height) {
                throw new IllegalArgumentException("Layer dimensions do not match the canvas.");
            }
        }
        layers.clear();
        for (Layer layer : replacement) {
            layers.add(layer.copy());
        }
        this.width = width;
        this.height = height;
        activeLayer = selectedLayer;
        undoStack.clear();
        redoStack.clear();
    }

    void addLayer() {
        int layerNumber = layers.size() + 1;
        while (hasLayerNamed("Layer " + layerNumber)) {
            layerNumber++;
        }
        layers.add(new Layer("Layer " + layerNumber,
                new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), 1.0f));
        activeLayer = layers.size() - 1;
    }

    private boolean hasLayerNamed(String name) {
        for (Layer layer : layers) {
            if (layer.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    boolean removeActiveLayer() {
        if (layers.size() <= 1) {
            return false;
        }
        layers.remove(activeLayer);
        activeLayer = Math.max(0, activeLayer - 1);
        return true;
    }

    boolean moveActiveLayer(int direction) {
        int target = activeLayer + direction;
        if (target < 0 || target >= layers.size()) {
            return false;
        }
        Layer moving = layers.remove(activeLayer);
        layers.add(target, moving);
        activeLayer = target;
        return true;
    }

    Snapshot snapshot() {
        return new Snapshot(layers, activeLayer);
    }

    void commit(Snapshot before) {
        if (before == null) {
            return;
        }
        undoStack.push(before);
        long pixelsPerSnapshot = (long) width * height * layers.size();
        int historyLimit = (int) Math.max(1,
                Math.min(HISTORY_LIMIT, HISTORY_PIXEL_BUDGET / Math.max(1L, pixelsPerSnapshot)));
        while (undoStack.size() > historyLimit) {
            undoStack.removeLast();
        }
        redoStack.clear();
    }

    boolean undo() {
        if (undoStack.isEmpty()) {
            return false;
        }
        redoStack.push(snapshot());
        restore(undoStack.pop());
        return true;
    }

    boolean redo() {
        if (redoStack.isEmpty()) {
            return false;
        }
        undoStack.push(snapshot());
        restore(redoStack.pop());
        return true;
    }

    BufferedImage compositeImage() {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        for (Layer layer : layers) {
            graphics.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER,
                    layer.opacity));
            graphics.drawImage(layer.image, 0, 0, null);
        }
        graphics.dispose();
        return result;
    }

    private void restore(Snapshot snapshot) {
        layers.clear();
        for (Layer layer : snapshot.layers) {
            layers.add(layer.copy());
        }
        width = snapshot.width;
        height = snapshot.height;
        activeLayer = Math.min(snapshot.activeLayer, layers.size() - 1);
    }

    static final class Snapshot {
        private final List<Layer> layers = new ArrayList<>();
        private final int activeLayer;
        private final int width;
        private final int height;

        Snapshot(List<Layer> source, int activeLayer) {
            for (Layer layer : source) {
                layers.add(layer.copy());
            }
            this.activeLayer = activeLayer;
            width = source.get(0).image.getWidth();
            height = source.get(0).image.getHeight();
        }
    }
}