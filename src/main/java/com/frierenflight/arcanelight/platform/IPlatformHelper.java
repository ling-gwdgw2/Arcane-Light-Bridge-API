// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.platform;

import java.nio.file.Path;

public interface IPlatformHelper {
    String getPlatformName();
    boolean isClient();
    boolean isModLoaded(String modId);
    Path getGameDirectory();
}
