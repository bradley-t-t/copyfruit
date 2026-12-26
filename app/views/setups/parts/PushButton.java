package views.setups.parts;

import constants.setups.SetupConstants;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/// A button that looks the same on every system. The main one is filled, and any other is outlined.
public final class PushButton extends JButton {
    private final boolean isMain;

    public PushButton(String label, boolean isMain, Runnable action) {
        super(label);
        this.isMain = isMain;
        setFont(getFont().deriveFont(Font.BOLD, 14f));
        setForeground(isMain ? Color.WHITE : SetupConstants.INK);
        setBorder(BorderFactory.createEmptyBorder(11, 20, 11, 20));
        setContentAreaFilled(false);
        setFocusPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addActionListener(event -> action.run());
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D pen = (Graphics2D) graphics.create();
        pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color fill = isMain ? SetupConstants.ACTION : SetupConstants.PAPER;
        if (getModel().isPressed()) fill = isMain ? SetupConstants.ACTION_PRESSED : SetupConstants.PANEL;
        pen.setColor(fill);
        pen.fillRoundRect(1, 1, getWidth() - 3, getHeight() - 3, SetupConstants.CORNER, SetupConstants.CORNER);
        if (!isMain || isFocusOwner()) {
            pen.setColor(isFocusOwner() ? SetupConstants.INK : SetupConstants.LINE);
            pen.setStroke(new BasicStroke(isFocusOwner() ? 2f : 1f));
            pen.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, SetupConstants.CORNER, SetupConstants.CORNER);
        }
        pen.dispose();
        super.paintComponent(graphics);
    }
}
