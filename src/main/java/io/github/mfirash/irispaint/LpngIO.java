package io.github.mfirash.irispaint;

import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

final class LpngIO {
    private static final String MAGIC = "IRISPAINT_LPNG";
    private static final int VERSION = 1;
    private static final String MANIFEST_ENTRY = "manifest.bin";
    private static final int MAX_LAYERS = 1024;

    private LpngIO() {
    }

    static void save(PaintDocument document, File file) throws IOException {
        List<Layer> layers = document.getLayers();
        ByteArrayOutputStream manifestBytes = new ByteArrayOutputStream();
        DataOutputStream manifest = new DataOutputStream(manifestBytes);
        manifest.writeUTF(MAGIC);
        manifest.writeInt(VERSION);
        manifest.writeInt(document.getWidth());
        manifest.writeInt(document.getHeight());
        manifest.writeInt(document.getActiveLayerIndex());
        manifest.writeInt(layers.size());
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            manifest.writeUTF(layer.name);
            manifest.writeFloat(layer.opacity);
            manifest.writeUTF(layerEntryName(i));
        }
        manifest.flush();

        try (ZipOutputStream archive = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(file)))) {
            archive.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
            archive.write(manifestBytes.toByteArray());
            archive.closeEntry();

            for (int i = 0; i < layers.size(); i++) {
                archive.putNextEntry(new ZipEntry(layerEntryName(i)));
                if (!ImageIO.write(layers.get(i).image, "png", archive)) {
                    throw new IOException("PNG image writer is unavailable.");
                }
                archive.closeEntry();
            }
        }
    }

    static LoadedDocument load(File file) throws IOException {
        try (ZipFile archive = new ZipFile(file)) {
            ZipEntry manifestEntry = archive.getEntry(MANIFEST_ENTRY);
            if (manifestEntry == null) {
                throw new IOException("This file is missing its LPNG manifest.");
            }

            try (DataInputStream manifest = new DataInputStream(
                    new BufferedInputStream(archive.getInputStream(manifestEntry)))) {
                if (!MAGIC.equals(manifest.readUTF())) {
                    throw new IOException("This is not an Iris Paint LPNG file.");
                }
                int version = manifest.readInt();
                if (version != VERSION) {
                    throw new IOException("Unsupported LPNG version: " + version);
                }
                int width = manifest.readInt();
                int height = manifest.readInt();
                if (width < 1 || height < 1 || width > PaintDocument.MAX_DIMENSION
                        || height > PaintDocument.MAX_DIMENSION
                        || (long) width * height > PaintDocument.MAX_PIXELS) {
                    throw new IOException("LPNG canvas dimensions are invalid or too large.");
                }
                int activeLayer = manifest.readInt();
                int layerCount = manifest.readInt();
                if (layerCount < 1 || layerCount > MAX_LAYERS
                        || activeLayer < 0 || activeLayer >= layerCount) {
                    throw new IOException("LPNG layer information is invalid.");
                }

                List<Layer> layers = new ArrayList<>();
                for (int i = 0; i < layerCount; i++) {
                    String name = manifest.readUTF();
                    float opacity = manifest.readFloat();
                    String imageName = manifest.readUTF();
                    if (Float.isNaN(opacity) || Float.isInfinite(opacity)
                            || opacity < 0.0f || opacity > 1.0f
                            || !layerEntryName(i).equals(imageName)) {
                        throw new IOException("LPNG layer metadata is invalid.");
                    }
                    ZipEntry imageEntry = archive.getEntry(imageName);
                    if (imageEntry == null) {
                        throw new IOException("LPNG is missing layer image " + imageName + ".");
                    }
                    BufferedImage image;
                    try (InputStream input = archive.getInputStream(imageEntry)) {
                        image = ImageIO.read(input);
                    }
                    if (image == null || image.getWidth() != width || image.getHeight() != height) {
                        throw new IOException("LPNG layer image has invalid dimensions.");
                    }
                    layers.add(new Layer(name, image, opacity));
                }
                return new LoadedDocument(layers, activeLayer, width, height);
            }
        }
    }

    private static String layerEntryName(int index) {
        return String.format("layers/layer-%04d.png", index);
    }

    static final class LoadedDocument {
        final List<Layer> layers;
        final int activeLayer;
        final int width;
        final int height;

        LoadedDocument(List<Layer> layers, int activeLayer, int width, int height) {
            this.layers = layers;
            this.activeLayer = activeLayer;
            this.width = width;
            this.height = height;
        }
    }
}
