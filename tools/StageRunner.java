import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/**
 * Runs the given JUnit 5 test classes and prints a one-line summary plus one line per failure.
 * Arguments: test classes, Class#method selectors, and optionally --exclude-tag=<tag>.
 * Exit code 0 = all green, 1 = something failed. Used by the defect-matrix script and for quick manual runs.
 *
 *   java -cp "lib/*:build/baseline/main:build/baseline/test:build/tools" StageRunner com.example.taskapi.Stage1ControllerWithStubServiceTest
 */
public final class StageRunner {

    public static void main(String[] classNames) {
        LauncherDiscoveryRequestBuilder builder = LauncherDiscoveryRequestBuilder.request();
        for (String selector : classNames) {
            if (selector.startsWith("--exclude-tag=")) {
                builder.filters(TagFilter.excludeTags(selector.substring("--exclude-tag=".length())));
            } else {
                builder.selectors(selector.contains("#")
                        ? DiscoverySelectors.selectMethod(selector)
                        : DiscoverySelectors.selectClass(selector));
            }
        }
        LauncherDiscoveryRequest request = builder.build();

        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        Launcher launcher = LauncherFactory.create();
        launcher.execute(request, listener);
        TestExecutionSummary summary = listener.getSummary();

        long millis = summary.getTimeFinished() - summary.getTimeStarted();
        System.out.printf("RESULT total=%d succeeded=%d failed=%d skipped=%d millis=%d%n",
                summary.getTestsFoundCount(), summary.getTestsSucceededCount(), summary.getTestsFailedCount(),
                summary.getTestsSkippedCount(), millis);

        for (TestExecutionSummary.Failure failure : summary.getFailures()) {
            String where = failure.getTestIdentifier().getSource()
                    .filter(MethodSource.class::isInstance)
                    .map(MethodSource.class::cast)
                    .map(source -> simpleName(source.getClassName()) + "#" + source.getMethodName())
                    .orElse(failure.getTestIdentifier().getDisplayName());
            String reason = String.valueOf(failure.getException()).replace('\n', ' ').replace('\r', ' ');
            if (reason.length() > 220) {
                reason = reason.substring(0, 220) + "...";
            }
            System.out.println("FAIL " + where + " | " + failure.getTestIdentifier().getDisplayName() + " | " + reason);
        }
        boolean green = summary.getTotalFailureCount() == 0 && summary.getTestsFoundCount() > 0;
        System.exit(green ? 0 : 1);
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}
