package github.anandb.netbeans.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.Color;
import java.io.InputStream;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.support.MapperSupplier;

/**
 * The notice card tint is a fixed pair from colors.json, like the chat bubbles:
 * no UIManager key may resolve it, so no LaF (Cupertino's brown controlShadow
 * included) can turn it dark.
 */
class NoticeBackgroundTest {

    @AfterEach
    void clearProperty() {
        System.clearProperty("beanbot.color.noticeBackground");
    }

    @Test
    void noticeTintIsFixedInBothThemes() throws Exception {
        JsonNode config = colorsJson();

        assertEquals(new Color(0xE9, 0xED, 0xF1),
                ColorRegistry.fromJson(config, false, Map.of()).get(ColorKey.notice_background));
        assertEquals(new Color(0x27, 0x2C, 0x33),
                ColorRegistry.fromJson(config, true, Map.of()).get(ColorKey.notice_background));
    }

    @Test
    void noticeTintDiffersFromPermissionAndAssistant() throws Exception {
        JsonNode config = colorsJson();

        ColorRegistry light = ColorRegistry.fromJson(config, false, Map.of());
        assertNotNull(light.get(ColorKey.notice_background));
        assertNotEquals(light.get(ColorKey.permission_bg), light.get(ColorKey.notice_background),
                "a notice must not borrow the permission prompt fill");
        assertNotEquals(light.get(ColorKey.bubble_assistant), light.get(ColorKey.notice_background),
                "a notice must not borrow the assistant bubble fill");

        ColorRegistry dark = ColorRegistry.fromJson(config, true, Map.of());
        assertNotEquals(dark.get(ColorKey.permission_bg), dark.get(ColorKey.notice_background));
        assertNotEquals(dark.get(ColorKey.bubble_assistant), dark.get(ColorKey.notice_background));
    }

    private static JsonNode colorsJson() throws Exception {
        try (InputStream in = NoticeBackgroundTest.class.getResourceAsStream(
                "/github/anandb/netbeans/ui/rendering/colors.json")) {
            assertNotNull(in, "colors.json must be on the test classpath");
            return MapperSupplier.get().readTree(in);
        }
    }
}
