// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

public final class AlbUnitTestRunner {

    private AlbUnitTestRunner() {}

    public static void main(String[] args) throws Exception {
        int totalPassed = 0;
        int totalFailed = 0;

        for (String clsName : args) {
            Class<?> cls = Class.forName(clsName);
            Object instance = cls.getDeclaredConstructor().newInstance();
            Method[] methods = cls.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));

            int suitePassed = 0;
            int suiteFailed = 0;
            for (Method m : methods) {
                if (!m.isAnnotationPresent(UnitTest.class)) continue;
                m.setAccessible(true);
                try {
                    m.invoke(instance);
                    suitePassed++;
                    totalPassed++;
                } catch (InvocationTargetException ite) {
                    Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
                    suiteFailed++;
                    totalFailed++;
                    System.out.println("  [FAIL] " + cls.getSimpleName() + "#" + m.getName() + ": " + cause);
                } catch (Throwable t) {
                    suiteFailed++;
                    totalFailed++;
                    System.out.println("  [FAIL] " + cls.getSimpleName() + "#" + m.getName() + ": " + t);
                }
            }
            if (suiteFailed == 0) {
                System.out.println("  [PASS] " + cls.getSimpleName() + ": " + suitePassed + "/" + suitePassed + " tests passed");
            } else {
                System.out.println("  [FAIL] " + cls.getSimpleName() + ": " + suitePassed + "/" + (suitePassed + suiteFailed) + " passed");
            }
        }

        if (totalFailed == 0) {
            System.out.println("OK: All " + totalPassed + " Java unit/integration tests passed across " + args.length + " suite(s).");
            System.exit(0);
        } else {
            System.out.println("FAIL: " + totalFailed + " test(s) failed out of " + (totalPassed + totalFailed) + ".");
            System.exit(1);
        }
    }
}
