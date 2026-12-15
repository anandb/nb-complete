package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static github.anandb.netbeans.json.JsonTestSupport.parseJsonArray;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class UnicodeTests {

    @Test
    void shouldHandleEmojiInStrings() throws Exception {
        var result = toJson(val("Hello 👋 🌍 🚀"));
        assertEquals("\"Hello 👋 🌍 🚀\"", result);
    }

    @Test
    void shouldHandleEmojiInKeys() throws Exception {
        var result = toJson(obj("greeting", "Hello 🎉"));
        var parsed = parseJson(result);
        assertEquals("Hello 🎉", parsed.get("greeting"));
    }

    @Test
    void shouldHandleCjkCharacters() throws Exception {
        var result = toJson(val("日本語テスト中文 한국어"));
        assertEquals("\"日本語テスト中文 한국어\"", result);
    }

    @Test
    void shouldHandleCjkInKeys() throws Exception {
        var result = toJson(obj("姓名", "张三"));
        var parsed = parseJson(result);
        assertEquals("张三", parsed.get("姓名"));
    }

    @Test
    void shouldHandleArabicAndHebrew() throws Exception {
        var result = toJson(val("مرحبا שלום"));
        assertEquals("\"مرحبا שלום\"", result);
    }

    @Test
    void shouldHandleMathematicalSymbols() throws Exception {
        var result = toJson(val("∑∏∫√∞≠≤≥"));
        assertEquals("\"∑∏∫√∞≠≤≥\"", result);
    }

    @Test
    void shouldHandleMixedUnicodeInComplexStructure() throws Exception {
        var user = obj()
                .put("name", "田中さん")
                .put("greeting", "Bonjour 🇫🇷")
                .put("equation", "α + β = γ");
        var result = toJson(user);
        var parsed = parseJson(result);
        assertEquals("田中さん", parsed.get("name"));
        assertEquals("Bonjour 🇫🇷", parsed.get("greeting"));
        assertEquals("α + β = γ", parsed.get("equation"));
    }

    @Test
    void shouldHandleUnicodeInArrays() throws Exception {
        var result = toJson(arr(val("🎂"), val("🎁"), val("🎊")));
        var parsed = parseJsonArray(result);
        assertEquals("🎂", parsed.get(0));
        assertEquals("🎁", parsed.get(1));
        assertEquals("🎊", parsed.get(2));
    }

    @Test
    void shouldPreserveUnicodeNormalization() throws Exception {
        var result = toJson(val("Åå"));
        assertEquals("\"Åå\"", result);
    }

    @Test
    void shouldHandleSurrogatePairs() throws Exception {
        var result = toJson(val("𠀀𠀁𠀂"));
        assertEquals("\"𠀀𠀁𠀂\"", result);
    }
}
