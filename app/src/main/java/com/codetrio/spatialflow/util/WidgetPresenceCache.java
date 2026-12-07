package com.codetrio.spatialflow.util;

import java.util.function.Supplier;

/** Empty results are cached too. AppWidgetProvider lifecycle callbacks invalidate this snapshot. */
public final class WidgetPresenceCache {
    private volatile int[][] snapshot;

    public synchronized int[][] get(Supplier<int[][]> load) {
        if (snapshot == null) snapshot = load.get();
        return snapshot;
    }

    public synchronized void invalidate() { snapshot = null; }
}
