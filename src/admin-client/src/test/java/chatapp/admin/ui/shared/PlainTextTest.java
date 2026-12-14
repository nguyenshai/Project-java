package chatapp.admin.ui.shared;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.basic.BasicHTML;
import java.awt.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Names, messages and reasons come from users: Swing must show "&lt;html&gt;..." as typed, not render it. */
class PlainTextTest {
    private static final String TYPED = "<html><img src='http://attacker.invalid/x.png'>";

    private static void assertPlain(Component component) {
        assertNull(((JComponent) component).getClientProperty(BasicHTML.propertyKey), "rendered as HTML");
    }

    @Test
    void labelsShowUserTextAsTyped() {
        assertPlain(Ui.label(TYPED, 14, false));
        assertPlain(Ui.muted(TYPED));
    }

    @Test
    void tableCellsShowUserTextAsTyped() {
        JTable table = Ui.table("Name");
        Ui.rows(table, java.util.Collections.singletonList(new Object[]{TYPED}));
        assertPlain(table.prepareRenderer(table.getCellRenderer(0, 0), 0, 0));
    }
}
