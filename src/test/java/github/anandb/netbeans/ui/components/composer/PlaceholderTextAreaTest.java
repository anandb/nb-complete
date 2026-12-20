package github.anandb.netbeans.ui.components.composer;


import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaceholderTextAreaTest {

    @Test
    void testPlaceholderGetterAndSetter() {
        PlaceholderTextArea area = new PlaceholderTextArea("Initial Placeholder");
        assertEquals("Initial Placeholder", area.getPlaceholder());

        area.setPlaceholder("New Placeholder");
        assertEquals("New Placeholder", area.getPlaceholder());
    }
}
