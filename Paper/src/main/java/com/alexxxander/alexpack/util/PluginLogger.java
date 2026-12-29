package com.alexxxander.alexpack.util;

import java.util.logging.Level;
import java.util.logging.Logger;

public class PluginLogger {
    private final Logger logger;

    public PluginLogger(Logger logger) {
        this.logger = logger;
    }

    public void info(String message) {
        this.logger.info(message);
    }

    public void warn(String message) {
        this.logger.warning(message);
    }

    public void error(String message) {
        this.logger.severe(message);
    }

    public void error(String message, Throwable throwable) {
        this.logger.log(Level.SEVERE, message, throwable);
    }
}
