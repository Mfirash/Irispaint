package io.github.mfirash.irispaint;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

final class Layer {
    final String name;
    final BufferedImage image;
    float opacity;

    Layer(String name, BufferedImage image, float opacity) {
        this.name = name;
        this.image = image;
        this.opacity = opacity;
    }

    Layer copy() {
        BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return new Layer(name, copy, opacity);
    }
}
