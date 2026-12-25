package views.setups.parts;

import constants.setups.SetupConstants;

import javax.swing.BorderFactory;
import javax.swing.JTextField;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/// A text field with the corners of the buttons beside it.
public final class RoundField extends JTextField {
    private final Color fill;
    private final Color line;

    public RoundField(Color fill, Color line, int height, int side) {
        this.fill = fill;
        this.line = line;
        setOpaque(false);
        setForeground(SetupConstants.INK);
        setCaretColor(SetupConstants.INK);
        setBorder(BorderFactory.createEmptyBorder(height, side, height, side));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D pen = (Graphics2D) graphics.create();
        pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        pen.setColor(fill);
        pen.fillRoundRect(1, 1, getWidth() - 3, getHeight() - 3, SetupConstants.CORNER, SetupConstants.CORNER);
        boolean isTyping = isFocusOwner() && isEditable();
        pen.setColor(isTyping ? SetupConstants.ACTION : line);
        pen.setStroke(new BasicStroke(isTyping ? 2f : 1f));
        pen.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, SetupConstants.CORNER, SetupConstants.CORNER);
        pen.dispose();
        super.paintComponent(graphics);
    }
}
