package com.cadabra;

/**
 * Plain main class that is NOT a subclass of Application.
 * Running this from an IDE (or a fat jar) avoids the
 * "JavaFX runtime components are missing" error.
 */
public class Launcher {
    public static void main(String[] args) {
        CadabraApp.main(args);
    }
}
