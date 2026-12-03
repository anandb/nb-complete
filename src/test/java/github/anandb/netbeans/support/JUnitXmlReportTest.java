package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JUnitXmlReportTest {

    @Test
    void summarizesNestedSuitesFromATestsuitesRoot(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <testsuites>
                  <testsuite name="Feature" tests="2" failures="1" errors="1">
                    <testcase name="testIndex" class="Tests\\Feature\\HomeTest"
                              file="/proj/tests/Feature/HomeTest.php" line="23" time="0.125">
                      <failure type="PHPUnit\\Framework\\ExpectationFailedException"
                               message="Failed asserting that 302 is identical to 200.">Stack trace ...</failure>
                    </testcase>
                    <testcase name="testStore" class="Tests\\Feature\\HomeTest" time="0.5"/>
                  </testsuite>
                  <testsuite name="Unit" tests="2" failures="0" errors="1">
                    <testcase name="testParse" class="Tests\\Unit\\ParserTest" time="0.25">
                      <error type="Error" message="Call to undefined method">Trace here</error>
                    </testcase>
                    <testcase name="testSkipped" class="Tests\\Unit\\ParserTest">
                      <skipped/>
                    </testcase>
                  </testsuite>
                </testsuites>
                """);

        JUnitXmlReport.Summary summary = JUnitXmlReport.parse(report.toFile()).orElseThrow();

        assertEquals(4, summary.tests());
        assertEquals(1, summary.failures());
        assertEquals(1, summary.errors());
        assertEquals(1, summary.skipped());
        assertEquals(0.88, summary.timeSeconds(), 0.001);

        List<JUnitXmlReport.Failure> failing = summary.failing();
        assertEquals(2, failing.size());

        JUnitXmlReport.Failure failure = failing.get(0);
        assertEquals("failure", failure.kind());
        assertEquals("Tests\\Feature\\HomeTest::testIndex", failure.test());
        assertEquals("PHPUnit\\Framework\\ExpectationFailedException", failure.type());
        assertEquals("Failed asserting that 302 is identical to 200.", failure.message());
        assertEquals("/proj/tests/Feature/HomeTest.php", failure.file());
        assertEquals(23, failure.line());
        assertEquals("Stack trace ...", failure.trace());

        assertEquals("error", failing.get(1).kind());
        assertEquals("Call to undefined method", failing.get(1).message());
        assertEquals("", failing.get(1).file(), "an absent file attribute is empty, and the tool omits it");
    }

    @Test
    void acceptsABareTestsuiteRoot(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <testsuite name="Unit">
                  <testcase name="a" class="A" time="1.5"/>
                  <testcase name="b" class="A" time="0.5"/>
                </testsuite>
                """);

        JUnitXmlReport.Summary summary = JUnitXmlReport.parse(report.toFile()).orElseThrow();

        assertEquals(2, summary.tests());
        assertEquals(0, summary.failing().size());
        assertEquals(2.0, summary.timeSeconds(), 0.001);
    }

    @Test
    void usesClassnameWhenClassIsAbsent(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <testsuite>
                  <testcase name="testIt" classname="App\\Test" >
                    <failure message="nope"/>
                  </testcase>
                  <testcase/>
                </testsuite>
                """);

        List<JUnitXmlReport.Failure> failing = JUnitXmlReport.parse(report.toFile()).orElseThrow().failing();

        assertEquals("App\\Test::testIt", failing.get(0).test());
    }

    @Test
    void truncatesAnOverlongTrace(@TempDir Path temp) throws IOException {
        String trace = "frame\n".repeat(JUnitXmlReport.MAX_TRACE_CHARS);
        Path report = write(temp, "junit.xml", """
                <testsuite>
                  <testcase name="t" class="C">
                    <failure message="boom">%s</failure>
                  </testcase>
                </testsuite>
                """.formatted(trace));

        String stored = JUnitXmlReport.parse(report.toFile()).orElseThrow().failing().get(0).trace();

        assertTrue(stored.endsWith("(truncated)"));
        assertTrue(stored.length() < trace.length());
    }

    @Test
    void refusesADoctype(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <?xml version="1.0"?>
                <!DOCTYPE testsuite [<!ENTITY x "y">]>
                <testsuite><testcase name="&x;"/></testsuite>
                """);

        assertEquals(Optional.empty(), JUnitXmlReport.parse(report.toFile()));
    }

    @Test
    void refusesMalformedXmlAndAForeignRoot(@TempDir Path temp) throws IOException {
        Path malformed = write(temp, "broken.xml", "<testsuite><testcase></testsuite>");
        Path foreign = write(temp, "other.xml", "<report><testcase name=\"a\"/></report>");

        assertEquals(Optional.empty(), JUnitXmlReport.parse(malformed.toFile()));
        assertEquals(Optional.empty(), JUnitXmlReport.parse(foreign.toFile()));
        assertEquals(Optional.empty(), JUnitXmlReport.parse(temp.resolve("missing.xml").toFile()));
    }

    @Test
    void countsFailureAndErrorOnTheSameTestcase(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <testsuite>
                  <testcase name="t" class="C" file="/proj/src/C.php" time="0.5">
                    <failure message="first"/>
                    <error type="Error" message="second">trace</error>
                  </testcase>
                </testsuite>
                """);

        JUnitXmlReport.Summary summary = JUnitXmlReport.parse(report.toFile()).orElseThrow();

        assertEquals(1, summary.tests());
        assertEquals(1, summary.failures());
        assertEquals(1, summary.errors());
        assertEquals(2, summary.failing().size());
        assertEquals("failure", summary.failing().get(0).kind());
        assertEquals("error", summary.failing().get(1).kind());
    }

    @Test
    void refusesAReportAboveTheSizeCap(@TempDir Path temp) throws IOException {
        Path huge = temp.resolve("huge.xml");
        try (OutputStream out = Files.newOutputStream(huge)) {
            byte[] megabyte = new byte[1024 * 1024];
            for (int i = 0; i < JUnitXmlReport.MAX_REPORT_BYTES / (1024 * 1024) + 1; i++) {
                out.write(megabyte);
            }
        }

        assertEquals(Optional.empty(), JUnitXmlReport.parse(huge.toFile()));
        assertTrue(JUnitXmlReport.looksLikeXml(write(temp, "small.xml", "<testsuite/>").toFile()));
        assertFalse(JUnitXmlReport.looksLikeXml(write(temp, "text.txt", "plain text").toFile()));
    }

    @Test
    void toleratesMissingAndNonNumericAttributes(@TempDir Path temp) throws IOException {
        Path report = write(temp, "junit.xml", """
                <testsuite>
                  <testcase name="t" class="C" line="not-a-number" time="x">
                    <failure/>
                  </testcase>
                </testsuite>
                """);

        JUnitXmlReport.Failure failure = JUnitXmlReport.parse(report.toFile()).orElseThrow().failing().get(0);

        assertNull(failure.line());
        assertEquals("", failure.message());
        assertEquals(0.0, JUnitXmlReport.parse(report.toFile()).orElseThrow().timeSeconds(), 0.001);
    }

    private static Path write(Path root, String name, String content) throws IOException {
        return Files.writeString(root.resolve(name), content);
    }
}
