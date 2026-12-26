// Compile-only API stub mirroring Zoltraak: Cinematic Edition (ABI v2.0 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

import java.util.Collections;
import java.util.List;

public final class ZoltraakLightSnapshot {
    public static final ZoltraakLightSnapshot EMPTY =
            new ZoltraakLightSnapshot(Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList());

    private final List<ZoltraakPointLight> points;
    private final List<ZoltraakCapsuleLight> capsules;
    private final List<ZoltraakSpotLight> spots;
    private final List<ZoltraakAreaLight> areas;

    public ZoltraakLightSnapshot(List<ZoltraakPointLight> points, List<ZoltraakCapsuleLight> capsules) {
        this(points, capsules, Collections.emptyList(), Collections.emptyList());
    }

    public ZoltraakLightSnapshot(
            List<ZoltraakPointLight> points,
            List<ZoltraakCapsuleLight> capsules,
            List<ZoltraakSpotLight> spots,
            List<ZoltraakAreaLight> areas
    ) {
        this.points = points != null ? points : Collections.emptyList();
        this.capsules = capsules != null ? capsules : Collections.emptyList();
        this.spots = spots != null ? spots : Collections.emptyList();
        this.areas = areas != null ? areas : Collections.emptyList();
    }

    public List<ZoltraakPointLight> pointLights() { return points; }
    public List<ZoltraakCapsuleLight> capsuleLights() { return capsules; }
    public List<ZoltraakSpotLight> spotLights() { return spots; }
    public List<ZoltraakAreaLight> areaLights() { return areas; }
    public boolean isEmpty() {
        return points.isEmpty() && capsules.isEmpty() && spots.isEmpty() && areas.isEmpty();
    }
    public int totalLightCount() {
        return points.size() + capsules.size() + spots.size() + areas.size();
    }
}
