package com.yegorkapomidorka.headswap.dex;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Paths;
import static org.junit.Assert.*;

/** HOG ADR 0066: activation never asks for sensitive notification content, it only resets the op to default. */
public final class SensitiveNotificationsTest {
    private static final String PKG = "com.hog.carlink";

    @Test public void resetToDefaultOnAndroid15Plus() {
        assertArrayEquals(new String[] { "appops", "set", PKG, "RECEIVE_SENSITIVE_NOTIFICATIONS", "default" },
            ManualAccessPolicy.sensitiveNotificationsReset(PKG, 35));
        assertNull(ManualAccessPolicy.sensitiveNotificationsReset(PKG, 34));
    }

    @Test public void launcherSourceNeverAllowsTheOp() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/yegorkapomidorka/headswap/dex/ManualAccessLauncher.java")), "UTF-8");
        assertFalse(src.contains("\"RECEIVE_SENSITIVE_NOTIFICATIONS\", \"allow\""));
        assertFalse(src.contains("RECEIVE_SENSITIVE_NOTIFICATIONS\", \"allow"));
    }
}
