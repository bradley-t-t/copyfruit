package views.setups.parts;

import constants.setups.SetupConstants;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;

/// Stacks the pieces of one page of the setup window, top to bottom.
public final class PageBuilder {
    private static final int INNER_WIDTH = SetupConstants.WIDTH - 2 * SetupConstants.MARGIN;
    private final JPanel page = new JPanel();

    public PageBuilder() {
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        page.setOpaque(false);
    }

    public JPanel page() {
        return page;
    }

    public PageBuilder title(String text) {
        JLabel title = new JLabel(text);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        title.setForeground(SetupConstants.INK);
        return add(title, 0);
    }

    public PageBuilder text(String text) {
        return add(wrapped(text, SetupConstants.INK, 14f), 8);
    }

    public PageBuilder note(String text) {
        return add(wrapped(text, SetupConstants.QUIET, 13f), 14);
    }

    public PageBuilder problem(String text) {
        return add(wrapped(text, SetupConstants.BAD, 13f), 12);
    }

    /// The pairing code, selectable so a screen reader and a keyboard can reach it.
    public PageBuilder code(String text) {
        JTextField code = new RoundField(SetupConstants.PANEL, SetupConstants.PANEL, 18, 0);
        code.setText(text);
        code.setEditable(false);
        code.setHorizontalAlignment(JTextField.CENTER);
        code.setFont(code.getFont().deriveFont(Font.BOLD, 40f));
        code.getAccessibleContext().setAccessibleName("Pairing code");
        return add(wide(code), 20);
    }

    public PageBuilder field(JTextField field, String label, float size) {
        JLabel name = new JLabel(label);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 13f));
        name.setForeground(SetupConstants.INK);
        name.setLabelFor(field);
        add(name, 18);
        field.setFont(field.getFont().deriveFont(Font.PLAIN, size));
        return add(wide(field), 6);
    }

    public PageBuilder buttons(JComponent... buttons) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        row.setOpaque(false);
        for (JComponent button : buttons) {
            if (row.getComponentCount() > 0) row.add(Box.createHorizontalStrut(10));
            row.add(button);
        }
        return add(wide(row), 22);
    }

    private PageBuilder add(JComponent piece, int gap) {
        if (gap > 0) page.add(Box.createVerticalStrut(gap));
        piece.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        page.add(piece);
        return this;
    }

    private static JComponent wide(JComponent piece) {
        piece.setMaximumSize(new Dimension(INNER_WIDTH, piece.getPreferredSize().height));
        return piece;
    }

    private static JTextArea wrapped(String text, Color color, float size) {
        JTextArea area = new JTextArea(text);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        // Text drawn at another scale can come out a little wider than it was measured.
        area.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 10));
        area.setFont(new JLabel().getFont().deriveFont(Font.PLAIN, size));
        area.setForeground(color);
        // A text area knows how tall its wrapped text is only once it has a width.
        area.setSize(INNER_WIDTH, Short.MAX_VALUE);
        area.setMaximumSize(new Dimension(INNER_WIDTH, area.getPreferredSize().height));
        area.setPreferredSize(new Dimension(INNER_WIDTH, area.getPreferredSize().height));
        return area;
    }
}
