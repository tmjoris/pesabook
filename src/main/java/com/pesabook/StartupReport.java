package com.pesabook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.metrics.buffering.BufferingApplicationStartup;
import org.springframework.boot.context.metrics.buffering.StartupTimeline;
import org.springframework.core.metrics.StartupStep;

import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Logs the slowest startup steps when STARTUP_TIMING is set. Used by CI to see
 * where a cold start goes on a fraction of a CPU; off everywhere else.
 */
final class StartupReport {

    private static final Logger log = LoggerFactory.getLogger(StartupReport.class);

    private StartupReport() {
    }

    static void log(BufferingApplicationStartup startup) {
        startup.getBufferedTimeline().getEvents().stream()
                .sorted(Comparator.comparing(StartupTimeline.TimelineEvent::getDuration).reversed())
                .limit(25)
                .forEach(e -> log.info("startup {} ms {} {}", e.getDuration().toMillis(),
                        e.getStartupStep().getName(), tags(e.getStartupStep())));
    }

    private static String tags(StartupStep step) {
        return StreamSupport.stream(step.getTags().spliterator(), false)
                .map(t -> t.getKey() + "=" + t.getValue())
                .collect(Collectors.joining(" "));
    }

}
