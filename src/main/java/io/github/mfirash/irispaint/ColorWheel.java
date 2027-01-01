package io.github.mfirash.irispaint;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.border.Border;
import javax.swing.text.NumberFormatter;

final class ColorWheel extends JPanel {
    private final Consumer<Color> colorChanged;
    private final JSlider brightnessSlider;
    private final JSlider[] rgbSliders = new JSlider[3];
    private final JFormattedTextField[] rgbFields = new JFormattedTextField[3];
    private final JTextField hexField = new JTextField(7);
    private final Border hexFieldBorder = hexField.getBorder();
    private final WheelCanvas wheelCanvas = new WheelCanvas();
    private float hue;
    private float saturation;
    private float brightness;
    private boolean updatingControls;

    ColorWheel(Color initialColor, Consumer<Color> colorChanged) {
        super(new BorderLayout(4, 4));
        this.colorChanged = colorChanged;
        float[] hsb = Color.RGBtoHSB(initialColor.getRed(), initialColor.getGreen(),
                initialColor.getBlue(), null);
        hue = hsb[0];
        saturation = hsb[1];
        brightness = hsb[2];

        brightnessSlider = new JSlider(SwingConstants.HORIZONTAL, 0, 100,
                Math.round(brightness * 100));
        brightnessSlider.setToolTipText("Adjust color brightness");
        brightnessSlider.addChangeListener(event -> {
            if (!updatingControls) {
                brightness = brightnessSlider.getValue() / 100.0f;
                wheelCanvas.repaint();
                syncControls(getColor());
                notifyColorChanged();
            }
        });

        String[] channelNames = {"R", "G", "B"};
        int[] channelValues = {initialColor.getRed(), initialColor.getGreen(),
            initialColor.getBlue()};
        for (int i = 0; i < channelNames.length; i++) {
            JSlider slider = new JSlider(0, 255, channelValues[i]);
            slider.setToolTipText(channelNames[i] + " color value (0-255)");
            rgbSliders[i] = slider;
            rgbFields[i] = createChannelField(channelValues[i]);
            slider.addChangeListener(event -> {
                if (!updatingControls) {
                    updateColorFromSliders();
                }
            });
            rgbFields[i].addPropertyChangeListener("value", event -> {
                if (!updatingControls) {
                    updateColorFromFields();
                }
            });
        }

        wheelCanvas.setToolTipText("Choose hue and saturation");
        add(wheelCanvas, BorderLayout.CENTER);
        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls, BoxLayout.Y_AXIS));
        JPanel brightnessPanel = new JPanel(new BorderLayout(4, 0));
        brightnessPanel.add(new JLabel("Brightness"), BorderLayout.WEST);
        brightnessPanel.add(brightnessSlider, BorderLayout.CENTER);
        controls.add(brightnessPanel);
        for (int i = 0; i < channelNames.length; i++) {
            JPanel channelPanel = new JPanel(new BorderLayout(4, 0));
            channelPanel.add(new JLabel(channelNames[i]), BorderLayout.WEST);
            channelPanel.add(rgbSliders[i], BorderLayout.CENTER);
            channelPanel.add(rgbFields[i], BorderLayout.EAST);
            controls.add(channelPanel);
        }
        JPanel hexPanel = new JPanel(new BorderLayout(4, 0));
        hexPanel.add(new JLabel("Hex"), BorderLayout.WEST);
        hexPanel.add(hexField, BorderLayout.CENTER);
        hexField.setToolTipText("Enter a color as #RRGGBB or RRGGBB");
        hexField.addActionListener(event -> applyHexColor());
        hexField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent event) {
                applyHexColor();
            }
        });
        controls.add(hexPanel);
        add(controls, BorderLayout.SOUTH);
        syncControls(initialColor);
        setPreferredSize(new Dimension(205, 360));
    }

    Color getColor() {
        return Color.getHSBColor(hue, saturation, brightness);
    }

    void setColor(Color color) {
        updateColor(color);
        notifyColorChanged();
    }

    void setColorFromCanvas(Color color) {
        updateColor(color);
    }

    private void updateColor(Color color) {
        float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);
        hue = hsb[0];
        saturation = hsb[1];
        brightness = hsb[2];
        syncControls(color);
        wheelCanvas.repaint();
    }

    private void selectAt(int x, int y) {
        double radius = wheelCanvas.getColorRadius();
        double dx = x - wheelCanvas.getCenterX();
        double dy = wheelCanvas.getCenterY() - y;
        double distance = Math.min(radius, Math.hypot(dx, dy));
        if (distance < 1.0) {
            saturation = 0.0f;
        } else {
            hue = (float) (Math.atan2(dy, dx) / (Math.PI * 2.0));
            if (hue < 0.0f) {
                hue += 1.0f;
            }
            saturation = (float) (distance / radius);
        }
        if (brightness == 0.0f) {
            brightness = 1.0f;
            updatingControls = true;
            brightnessSlider.setValue(100);
            updatingControls = false;
        }
        wheelCanvas.repaint();
        syncControls(getColor());
        notifyColorChanged();
    }

    private JFormattedTextField createChannelField(int value) {
        NumberFormatter formatter = new NumberFormatter();
        formatter.setValueClass(Integer.class);
        formatter.setMinimum(0);
        formatter.setMaximum(255);
        formatter.setAllowsInvalid(false);
        formatter.setCommitsOnValidEdit(false);

        JFormattedTextField field = new JFormattedTextField(formatter);
        field.setColumns(3);
        field.setValue(value);
        field.setFocusLostBehavior(JFormattedTextField.COMMIT_OR_REVERT);
        return field;
    }

    private void updateColorFromSliders() {
        setColor(new Color(rgbSliders[0].getValue(), rgbSliders[1].getValue(),
                rgbSliders[2].getValue()));
    }

    private void updateColorFromFields() {
        setColor(new Color(
                ((Number) rgbFields[0].getValue()).intValue(),
                ((Number) rgbFields[1].getValue()).intValue(),
                ((Number) rgbFields[2].getValue()).intValue()));
    }

    private void syncControls(Color color) {
        updatingControls = true;
        brightnessSlider.setValue(Math.round(brightness * 100));
        int[] channels = {color.getRed(), color.getGreen(), color.getBlue()};
        for (int i = 0; i < channels.length; i++) {
            rgbSliders[i].setValue(channels[i]);
            rgbFields[i].setValue(channels[i]);
        }
        hexField.setText(String.format("#%02X%02X%02X",
                color.getRed(), color.getGreen(), color.getBlue()));
        hexField.setBorder(hexFieldBorder);
        hexField.setToolTipText("Enter a color as #RRGGBB or RRGGBB");
        updatingControls = false;
    }

    private void applyHexColor() {
        String value = hexField.getText().trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (!value.matches("[0-9a-fA-F]{6}")) {
            hexField.setBorder(BorderFactory.createLineBorder(Color.RED));
            hexField.setToolTipText("Invalid color. Enter #RRGGBB or RRGGBB.");
            return;
        }
        int rgb = Integer.parseInt(value, 16);
        setColor(new Color(rgb));
    }

    private void notifyColorChanged() {
        colorChanged.accept(getColor());
    }

    private final class WheelCanvas extends JPanel {
        private BufferedImage wheelImage;
        private int imageDiameter;

        WheelCanvas() {
            setOpaque(false);
            setPreferredSize(new Dimension(174, 174));
            setMinimumSize(new Dimension(130, 130));
            MouseAdapter mouseHandler = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent event) {
                    selectAt(event.getX(), event.getY());
                }

                @Override
                public void mouseDragged(MouseEvent event) {
                    selectAt(event.getX(), event.getY());
                }
            };
            addMouseListener(mouseHandler);
            addMouseMotionListener(mouseHandler);
        }

        double getCenterX() {
            return getWidth() / 2.0;
        }

        double getCenterY() {
            return getHeight() / 2.0;
        }

        double getColorRadius() {
            return Math.max(1.0, (Math.min(getWidth(), getHeight()) - 16) / 2.0);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            int diameter = Math.min(getWidth(), getHeight()) - 16;
            if (diameter < 1) {
                return;
            }
            if (wheelImage == null || imageDiameter != diameter) {
                wheelImage = createWheelImage(diameter);
                imageDiameter = diameter;
            }

            int left = (getWidth() - diameter) / 2;
            int top = (getHeight() - diameter) / 2;
            double radius = diameter / 2.0;
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(wheelImage, left, top, null);
            g.setColor(new Color(60, 60, 60));
            g.setStroke(new BasicStroke(1.0f));
            g.drawOval(left, top, diameter - 1, diameter - 1);

            double angle = hue * Math.PI * 2.0;
            double markerRadius = saturation * radius;
            int markerX = (int) Math.round(getCenterX() + Math.cos(angle) * markerRadius);
            int markerY = (int) Math.round(getCenterY() - Math.sin(angle) * markerRadius);
            g.setColor(Color.BLACK);
            g.fillOval(markerX - 7, markerY - 7, 14, 14);
            g.setColor(Color.WHITE);
            g.fillOval(markerX - 5, markerY - 5, 10, 10);
            g.dispose();
        }

        private BufferedImage createWheelImage(int diameter) {
            BufferedImage image = new BufferedImage(diameter, diameter,
                    BufferedImage.TYPE_INT_ARGB);
            double radius = diameter / 2.0;
            double center = (diameter - 1) / 2.0;
            for (int y = 0; y < diameter; y++) {
                for (int x = 0; x < diameter; x++) {
                    double dx = x - center;
                    double dy = center - y;
                    double distance = Math.hypot(dx, dy);
                    if (distance <= radius) {
                        float pixelHue = (float) (Math.atan2(dy, dx) / (Math.PI * 2.0));
                        if (pixelHue < 0.0f) {
                            pixelHue += 1.0f;
                        }
                        float pixelSaturation = (float) (distance / radius);
                        image.setRGB(x, y,
                                Color.HSBtoRGB(pixelHue, pixelSaturation, 1.0f));
                    }
                }
            }
            return image;
        }
    }
}
