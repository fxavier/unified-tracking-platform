package com.utp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import org.slf4j.LoggerFactory;

/** Reads everything the backend logs during the tests and keeps what must never be there. */
class LogWatch extends AppenderBase<ILoggingEvent> {

    private static final Pattern FORBIDDEN = Pattern.compile(
            // Coordinates: the ones tests use, their names, and PostGIS's text and binary forms.
            "-2[56][.,]\\d|(?i:latitude|longitude)|POINT ?\\(|0101000020E6100000"
                    // Tokens: signed and test ones, long random ones such as in a download link, and the shared secrets.
                    + "|\\beyJ[\\w-]{10}|Bearer \\S|(?<![\\w-])(?=[\\w-]*\\d)[\\w-]{40,}|" + HttpTest.TRACCAR_SECRET + "|" + FakeTraccar.TOKEN
                    // Email addresses.
                    + "|[\\w.+-]+@[\\w-]+(\\.[\\w-]+)*\\.[a-z]{2,}\\b");

    /** Where a class in a stack trace comes from. The names of some libraries look like long tokens. */
    private static final Pattern LIBRARY = Pattern.compile("~?\\[[^\\]\\s]*\\.jar:[^\\]]*\\]");

    private static final LogWatch INSTANCE = new LogWatch();

    private final List<String> found = Collections.synchronizedList(new ArrayList<>());

    /** Whenever UTP starts, because Spring Boot resets the logging just before. */
    static void attach() {
        var root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        if (!root.isAttached(INSTANCE)) {
            INSTANCE.setContext(root.getLoggerContext());
            INSTANCE.start();
            root.addAppender(INSTANCE);
        }
    }

    /** @return the offending entries since the last call */
    static List<String> takeFound() {
        synchronized (INSTANCE.found) {
            var found = List.copyOf(INSTANCE.found);
            INSTANCE.found.clear();
            return found;
        }
    }

    @Override
    protected void append(ILoggingEvent event) {
        // Not the backend: containers with long random names, and the test client, which prints a request with its token when an
        // expectation fails, also where the test does not mind.
        if (Stream.of("tc.", "org.testcontainers.", "org.springframework.test.").anyMatch(event.getLoggerName()::startsWith)) {
            return;
        }
        var text = event.getLoggerName() + ": " + event.getFormattedMessage() + " " + event.getKeyValuePairs() + " " + event.getMDCPropertyMap()
                + "\n" + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
        if (FORBIDDEN.matcher(LIBRARY.matcher(text).replaceAll("")).find()) {
            found.add(text);
        }
    }
}
