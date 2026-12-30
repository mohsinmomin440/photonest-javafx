package com.photonest.app;

import javafx.application.Application;

/**
 * Plain classpath entry point that launches {@link App} without extending {@link Application}.
 */
public final class Launcher {

    private Launcher() {}

    public static void main(String[] args) {
        Application.launch(App.class, args);
    }
}
