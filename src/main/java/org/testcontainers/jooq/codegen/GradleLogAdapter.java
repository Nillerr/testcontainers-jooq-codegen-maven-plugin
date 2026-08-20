package org.testcontainers.jooq.codegen;

import org.apache.maven.plugin.logging.Log;
import org.gradle.api.logging.Logger;

/**
 * Adapter to use Gradle's Logger as a Maven Log.
 */
public class GradleLogAdapter implements Log {
    private final Logger logger;

    public GradleLogAdapter(Logger logger) {
        this.logger = logger;
    }

    @Override
    public boolean isDebugEnabled() {
        return logger.isDebugEnabled();
    }

    @Override
    public void debug(CharSequence content) {
        logger.debug(content.toString());
    }

    @Override
    public void debug(CharSequence content, Throwable error) {
        logger.debug(content.toString(), error);
    }

    @Override
    public void debug(Throwable error) {
        logger.debug("", error);
    }

    @Override
    public boolean isInfoEnabled() {
        return logger.isInfoEnabled();
    }

    @Override
    public void info(CharSequence content) {
        logger.info(content.toString());
    }

    @Override
    public void info(CharSequence content, Throwable error) {
        logger.info(content.toString(), error);
    }

    @Override
    public void info(Throwable error) {
        logger.info("", error);
    }

    @Override
    public boolean isWarnEnabled() {
        return logger.isWarnEnabled();
    }

    @Override
    public void warn(CharSequence content) {
        logger.warn(content.toString());
    }

    @Override
    public void warn(CharSequence content, Throwable error) {
        logger.warn(content.toString(), error);
    }

    @Override
    public void warn(Throwable error) {
        logger.warn("", error);
    }

    @Override
    public boolean isErrorEnabled() {
        return logger.isErrorEnabled();
    }

    @Override
    public void error(CharSequence content) {
        logger.error(content.toString());
    }

    @Override
    public void error(CharSequence content, Throwable error) {
        logger.error(content.toString(), error);
    }

    @Override
    public void error(Throwable error) {
        logger.error("", error);
    }
}
