package com.codetrio.spatialflow.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Log;


import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Utility class to manage app cache and clean up temp files.
 * Clears old temporary files (FFmpeg output, temp audio copies) on startup
 * to prevent app size bloat.
 */
public class CacheManager {

    private static final String TAG = "CacheManager";
    private static final AtomicBoolean scheduled = new AtomicBoolean();
    private static final long MINIMUM_AGE_MS = TimeUnit.DAYS.toMillis(1);

    // File patterns to clean
    private static final String[] TEMP_FILE_PREFIXES = {
            "temp_", // Audio temp copies from AudioFileManager
            "8d_audio_", // 8D processed audio from AudioPlaybackService
    };

    // Directories to clean
    private static final String[] CACHE_SUBDIRS = {
            "SpatialFlow_output" // FFmpeg output directory
    };

    /**
     * Clear old cache files on app startup.
     * Runs on background thread to avoid blocking main thread.
     */
    public static void clearOldCache(Context context) {
        if (!scheduled.compareAndSet(false, true)) return;
        Context appContext = context.getApplicationContext();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                int deletedCount = 0;
                long freedBytes = 0;

                File cacheDir = appContext.getCacheDir();
                long cutoff = System.currentTimeMillis() - MINIMUM_AGE_MS;
                if (cacheDir != null && cacheDir.exists()) {
                    // Clean temp files with known prefixes
                    File[] files = cacheDir.listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (shouldDeleteFile(file) && file.lastModified() < cutoff) {
                                long size = file.length();
                                if (file.delete()) {
                                    deletedCount++;
                                    freedBytes += size;
                                }
                            }
                        }
                    }

                    // Clean subdirectories
                    for (String subdir : CACHE_SUBDIRS) {
                        File dir = new File(cacheDir, subdir);
                        if (dir.exists() && dir.isDirectory()) {
                            long dirSize = deleteExpiredFiles(dir, cutoff);
                            if (dirSize > 0) {
                                deletedCount++;
                                freedBytes += dirSize;
                            }
                        }
                    }
                }

                if (deletedCount > 0) {
                    Log.d(TAG, "Cache cleanup: deleted " + deletedCount + " files, freed " +
                            formatSize(freedBytes));
                } else {
                    Log.d(TAG, "Cache cleanup: no old files to delete");
                }

            } catch (Exception e) {
                Log.e(TAG, "Cache cleanup failed: " + e.getMessage(), e);
            }
        });
        executor.shutdown();
    }

    /**
     * Check if a file should be deleted based on its name prefix.
     */
    private static boolean shouldDeleteFile(File file) {
        if (file == null || !file.isFile())
            return false;

        String name = file.getName();
        for (String prefix : TEMP_FILE_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Recursively delete a directory and all its contents.
     * 
     * @return Total bytes deleted
     */
    static long deleteExpiredFiles(File dir, long cutoff) {
        long totalSize = 0;

        if (dir == null || !dir.exists())
            return 0;

        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    totalSize += deleteExpiredFiles(file, cutoff);
                } else if (file.lastModified() < cutoff) {
                    long bytes = file.length();
                    if (file.delete()) totalSize += bytes;
                }
            }
        }
        // A current remux/download may be writing in this directory. Only remove empty dirs.
        if (dir.lastModified() < cutoff) dir.delete();
        return totalSize;
    }

    /**
     * Format bytes to human-readable string.
     */
    @SuppressLint("DefaultLocale")
    private static String formatSize(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
