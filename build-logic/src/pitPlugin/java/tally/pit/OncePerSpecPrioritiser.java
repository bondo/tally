package tally.pit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.pitest.classinfo.ClassName;
import org.pitest.classpath.CodeSource;
import org.pitest.coverage.CoverageDatabase;
import org.pitest.coverage.TestInfo;
import org.pitest.mutationtest.build.DefaultTestPrioritiserFactory;
import org.pitest.mutationtest.build.TestPrioritiser;
import org.pitest.mutationtest.build.TestPrioritiserFactory;

/**
 * Runs each Kotest spec once per mutant (M2-390.3). PIT's JUnit 5 plugin makes one unit of every test and asks for it by its unique
 * id, which the Kotest engine answers with the whole spec: the unit runs every test of the spec and reports each failure. So a mutant
 * that n tests of a spec cover ran the spec n times, with the same answer each time. PIT's own order is kept and only the first unit of
 * a spec stays. Units of other engines run just their own test and all stay.
 *
 * <p>The unit that stays is timed as the whole spec, which is what it runs: PIT's timeout counts from that time, and a mutant that
 * times out counts as found.
 *
 * <p>Compiled and put on PIT's classpath by PitestPlugin.kt; PIT loads it by META-INF/services. Tested by scripts/test_pit_task.py.
 */
public final class OncePerSpecPrioritiser implements TestPrioritiserFactory {
    private static final Pattern SPEC = Pattern.compile("\\[engine:kotest]/\\[spec:([^]]+)]");

    @Override
    public String description() {
        return "Each Kotest spec once per mutant";
    }

    @Override
    public TestPrioritiser makeTestPrioritiser(Properties properties, CodeSource code, CoverageDatabase coverage) {
        TestPrioritiser every = new DefaultTestPrioritiserFactory().makeTestPrioritiser(properties, code, coverage);
        Map<String, Integer> millis = specMillis(code, coverage);
        return mutation -> {
            List<TestInfo> kept = new ArrayList<>();
            Set<String> specs = new HashSet<>();
            for (TestInfo test : every.assignTests(mutation)) {
                String spec = spec(test);
                if (spec == null) {
                    kept.add(test);
                } else if (specs.add(spec)) {
                    String testClass = TestInfo.toDefiningClassName().apply(test).asJavaName();
                    int blocks = test.getNumberOfBlocksCovered();
                    kept.add(new TestInfo(testClass, test.getName(), millis.get(spec), Optional.empty(), blocks));
                }
            }
            return kept;
        };
    }

    /** The time of each spec: that of all its tests that ran any of the code under test. */
    private static Map<String, Integer> specMillis(CodeSource code, CoverageDatabase coverage) {
        Map<String, TestInfo> tests = new HashMap<>();
        for (ClassName covered : code.getCodeUnderTestNames()) {
            for (TestInfo test : coverage.getTestsForClass(covered)) {
                tests.put(test.getName(), test);
            }
        }
        Map<String, Integer> millis = new HashMap<>();
        for (TestInfo test : tests.values()) {
            String spec = spec(test);
            if (spec != null) {
                millis.merge(spec, test.getTime(), Integer::sum);
            }
        }
        return millis;
    }

    /** The Kotest spec of a unit, null for a unit of another engine. */
    private static String spec(TestInfo test) {
        Matcher found = SPEC.matcher(test.getName());
        return found.find() ? found.group(1) : null;
    }
}
