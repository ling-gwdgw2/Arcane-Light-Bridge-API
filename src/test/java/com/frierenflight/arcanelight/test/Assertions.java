// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import java.util.Objects;

public final class Assertions {

    private Assertions() {}

    public static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError(msg);
    }

    public static void assertEquals(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected: <" + expected + ">, actual: <" + actual + ">");
        }
    }

    public static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " — expected: <" + expected + ">, actual: <" + actual + ">");
        }
    }

    public static void assertEquals(double expected, double actual, double eps, String msg) {
        if (!Double.isFinite(actual) || Math.abs(expected - actual) > eps) {
            throw new AssertionError(msg + " — expected: <" + expected + " +/- " + eps + ">, actual: <" + actual + ">");
        }
    }

    public static void assertNotNull(Object obj, String msg) {
        if (obj == null) throw new AssertionError(msg + " — was null");
    }

    public static void assertNull(Object obj, String msg) {
        if (obj != null) throw new AssertionError(msg + " — expected null, got: " + obj);
    }
}
