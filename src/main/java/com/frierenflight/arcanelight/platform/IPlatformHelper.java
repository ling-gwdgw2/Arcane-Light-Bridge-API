// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.platform;

import java.nio.file.Path;

public interface IPlatformHelper {
    String getPlatformName();
    boolean isClient();
    boolean isModLoaded(String modId);
    Path getGameDirectory();
}
