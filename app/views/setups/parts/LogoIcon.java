package views.setups.parts;

import constants.setups.SetupConstants;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/// Draws .github/logo.svg at any size.
public record LogoIcon(int size) implements Icon {
    private static final double DRAWN_SIZE = 128;

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }

    public Image image() {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics graphics = image.createGraphics();
        paintIcon(null, graphics, 0, 0);
        graphics.dispose();
        return image;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D pen = (Graphics2D) graphics.create();
        pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        pen.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        pen.translate(x, y);
        pen.scale(size / DRAWN_SIZE, size / DRAWN_SIZE);
        Path2D sheet = new Path2D.Double();
        sheet.moveTo(31.5, 82);
        sheet.lineTo(30.5, 82);
        sheet.curveTo(21.7, 82, 14.5, 74.8, 14.5, 66);
        sheet.lineTo(14.5, 37);
        sheet.curveTo(14.5, 28.2, 21.7, 21, 30.5, 21);
        sheet.lineTo(66, 21);
        pen.setColor(SetupConstants.LOGO_RED);
        pen.setStroke(new BasicStroke(13, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        pen.draw(sheet);
        pen.setColor(SetupConstants.LOGO_ORANGE);
        pen.fill(new RoundRectangle2D.Double(46, 46, 74, 74, 52, 52));
        Path2D leaf = new Path2D.Double();
        leaf.moveTo(82, 38);
        leaf.curveTo(82, 19, 94, 8, 117, 8);
        leaf.curveTo(117, 27, 105, 38, 82, 38);
        pen.setColor(SetupConstants.LOGO_GREEN);
        pen.fill(leaf);
        pen.dispose();
    }
}
