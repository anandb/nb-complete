package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.openide.util.ImageUtilities;

class HolidaySupportTest {

    private static final List<String> PI_DAY_ICONS = List.of("holidays/pi-symbol.svg");

    @Test
    void bundledCalendarDefinesEachHolidayOnItsDate() {
        HolidaySupport calendar = HolidaySupport.loadDefault();

        assertEquals(60, calendar.celebrationMinutes());
        assertEquals(30, calendar.themes().size());
        HolidaySupport.Theme piDay = calendar.themes().stream()
                .filter(theme -> theme.greeting().equals("Happy Pi Day"))
                .findFirst().orElseThrow();
        assertEquals(PI_DAY_ICONS, piDay.icons());
        assertEquals(LocalDate.of(2026, 3, 14), piDay.dateIn(2026));

        HolidaySupport.Theme turingDay = calendar.themes().stream()
                .filter(theme -> theme.greeting().equals("Happy Alan Turing Day"))
                .findFirst().orElseThrow();
        assertEquals(LocalDate.of(2026, 6, 23), turingDay.dateIn(2026));
        assertEquals(List.of("holidays/turing-tape.svg"), turingDay.icons());

        HolidaySupport.Theme adaDay = calendar.themes().stream()
                .filter(theme -> theme.greeting().equals("Happy Ada Lovelace Day"))
                .findFirst().orElseThrow();
        assertEquals(new HolidaySupport.NthWeekday(Month.OCTOBER, DayOfWeek.TUESDAY, 2),
                adaDay.rule());
        assertEquals(LocalDate.of(2025, 10, 14), adaDay.dateIn(2025));
        assertEquals(LocalDate.of(2026, 10, 13), adaDay.dateIn(2026));
        assertEquals(LocalDate.of(2027, 10, 12), adaDay.dateIn(2027));
    }

    @Test
    void everyHolidayOffersOneIcon() {
        for (HolidaySupport.Theme theme : HolidaySupport.loadDefault().themes()) {
            assertEquals(1, theme.icons().size(),
                    theme.greeting() + " has " + theme.icons().size() + " icons");
        }
    }

    @Test
    void holidayDatesAreExactAndYearAgnostic() {
        HolidaySupport calendar = HolidaySupport.loadDefault();

        assertTrue(calendar.isHoliday(LocalDate.of(2026, 1, 1)), "Unix Epoch Day");
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 1, 2)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 1, 10)), "Donald Knuth Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 2, 7)), "e-Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 2, 20)), "Python Birthday");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 3, 14)), "Pi Day");
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 3, 13)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 3, 15)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 3, 23)), "Emmy Noether Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 4, 7)), "Git Birthday");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 4, 15)), "Euler's Birthday");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 4, 30)), "Claude Shannon Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 5, 11)), "Edsger Dijkstra Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 5, 23)), "Java Birthday");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 6, 19)), "Blaise Pascal Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 6, 23)), "Alan Turing Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 6, 28)), "Tau Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 7, 1)), "Leibniz Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 7, 22)), "Pi Approximation Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 8, 1)), "World Wide Web Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 8, 17)), "Margaret Hamilton Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 8, 25)), "Linux Birthday");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 9, 9)), "First Computer Bug Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 9, 13)), "Programmer's Day");
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 9, 12)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 9, 17)), "Bernhard Riemann Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2025, 10, 14)), "Ada Lovelace Day 2025");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 13)), "Ada Lovelace Day 2026");
        assertTrue(calendar.isHoliday(LocalDate.of(2027, 10, 12)), "Ada Lovelace Day 2027");
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 10, 6)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 10, 14)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 12, 10)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 16)), "Quaternion Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 29)), "Internet Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 11, 2)), "George Boole Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 11, 23)), "Fibonacci Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 12, 9)), "Grace Hopper Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 12, 22)), "Ramanujan Day");
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 12, 28)), "John von Neumann Day");

        assertFalse(calendar.isHoliday(LocalDate.of(2026, 2, 14)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 7, 15)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 10, 31)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 11, 26)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 12, 25)));

        assertEquals(1, calendar.themesOn(LocalDate.of(2026, 3, 14)).size(),
                "each date belongs to one holiday");
        assertTrue(calendar.isHoliday(LocalDate.of(2027, 3, 14)), "dates repeat each year");
    }

    @Test
    void celebrationUsesTheDaysHolidayAndIcon() {
        HolidaySupport calendar = HolidaySupport.loadDefault();
        LocalDate piDay = LocalDate.of(2026, 3, 14);

        HolidaySupport.Celebration celebration = calendar.celebrationFor(piDay, 42L);
        assertNotNull(celebration);
        assertEquals("Happy Pi Day", celebration.greeting());
        assertTrue(PI_DAY_ICONS.contains(celebration.iconName()));

        assertEquals(celebration, calendar.celebrationFor(piDay, 42L),
                "the same session keeps the same choice");
        assertNull(calendar.celebrationFor(LocalDate.of(2026, 7, 15), 42L));
    }

    @Test
    void duplicateHolidayDatesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"A","date":"01-01","icons":["a.svg"]},
                  {"greeting":"B","date":"01-01","icons":["b.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"A","nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":2},
                   "icons":["a.svg"]},
                  {"greeting":"B","nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":2},
                   "icons":["b.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"A","nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":2},
                   "icons":["a.svg"]},
                  {"greeting":"B","date":"10-10","icons":["b.svg"]}]}
                """));
    }

    @Test
    void nonOverlappingNthWeekdayRulesAreAccepted() {
        HolidaySupport calendar = HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"First","nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":1},
                   "icons":["a.svg"]},
                  {"greeting":"Second","nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":2},
                   "icons":["b.svg"]},
                  {"greeting":"Wed","nthWeekday":{"month":10,"weekday":"WEDNESDAY","occurrence":2},
                   "icons":["c.svg"]},
                  {"greeting":"Fixed","date":"10-29","icons":["d.svg"]}]}
                """);

        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 6)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 13)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 14)));
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 10, 29)));
    }

    @Test
    void randomCelebrationKeepsGreetingAndIconFromTheSameHoliday() {
        HolidaySupport calendar = HolidaySupport.loadDefault();
        Map<String, Set<String>> iconsByGreeting = new HashMap<>();
        for (HolidaySupport.Theme theme : calendar.themes()) {
            iconsByGreeting.put(theme.greeting(), Set.copyOf(theme.icons()));
        }

        for (int i = 0; i < 50; i++) {
            HolidaySupport.Celebration celebration = calendar.randomCelebration();
            assertNotNull(celebration);
            assertTrue(iconsByGreeting.containsKey(celebration.greeting()));
            assertTrue(iconsByGreeting.get(celebration.greeting()).contains(celebration.iconName()),
                    celebration.greeting() + " got unrelated icon " + celebration.iconName());
        }
        assertNull(HolidaySupport.empty().randomCelebration());
    }

    @Test
    void everyConfiguredIconExistsAndLoads() {
        HolidaySupport calendar = HolidaySupport.loadDefault();

        for (HolidaySupport.Theme theme : calendar.themes()) {
            for (String icon : theme.icons()) {
                String path = "github/anandb/netbeans/ui/icons/" + icon;
                URL resource = HolidaySupport.class.getClassLoader().getResource(path);
                assertNotNull(resource, "missing icon resource: " + icon);
                assertNotNull(ImageUtilities.loadImage(path, true), "icon does not load: " + icon);
            }
        }
    }

    @Test
    void emptyCalendarNeverCelebrates() {
        HolidaySupport empty = HolidaySupport.empty();

        assertTrue(empty.themes().isEmpty());
        assertFalse(empty.isHoliday(LocalDate.of(2026, 12, 25)));
        assertNull(empty.celebrationFor(LocalDate.of(2026, 12, 25), 1L));
    }

    @Test
    void parseReadsCountsAndHolidays() {
        HolidaySupport calendar = HolidaySupport.parse("""
                {"celebrationMinutes":45,
                 "holidays":[{"greeting":"Test","date":"03-01","icons":["a.svg"]}]}
                """);

        assertEquals(45, calendar.celebrationMinutes());
        assertTrue(calendar.isHoliday(LocalDate.of(2026, 3, 1)));
        assertFalse(calendar.isHoliday(LocalDate.of(2026, 3, 2)));
    }

    @Test
    void rejectsMalformedCalendars() {
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("{}"));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":0,"holidays":[]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"date":"12-01","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","date":"12-01","icons":[]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","date":"13-01","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","date":"12/01","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","start":"12-01","end":"12-02","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","date":"10-13",
                   "nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":2},"icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test","nthWeekday":"10-tue-2","icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test",
                   "nthWeekday":{"month":10,"weekday":"TUESDAY","occurrence":5},
                   "icons":["a.svg"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> HolidaySupport.parse("""
                {"celebrationMinutes":60,"holidays":[
                  {"greeting":"Test",
                   "nthWeekday":{"month":10,"weekday":"FUNDAY","occurrence":2},
                   "icons":["a.svg"]}]}
                """));
    }
}
