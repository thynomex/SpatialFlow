package com.codetrio.spatialflow.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public class AudioFileManager {

    private static final String TAG = "AudioFileManager";

    public static String getRealPathFromURI(Context context, Uri uri) {
        if (uri == null) return null;

        try {
            String fileName = getFileName(context, uri);
            File tempFile = new File(context.getCacheDir(),
                    "temp_" + System.currentTimeMillis() + "_" + fileName);

            try (InputStream inputStream = context.getContentResolver().openInputStream(uri);
                 FileOutputStream outputStream = new FileOutputStream(tempFile)) {

                if (inputStream == null) {
                    Log.e(TAG, "Cannot open input stream from URI");
                    return null;
                }

                byte[] buffer = new byte[8192];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, read);
                }
            }

            return tempFile.getAbsolutePath();

        } catch (IOException e) {
            Log.e(TAG, "Error extracting file from URI: " + e.getMessage(), e);
            return null;
        }
    }

    public static File createOutputFile(Context context, String fileName) {
        if (!fileName.toLowerCase(Locale.ROOT).matches(".*\\.(m4a|mp3|mp4|webm|ogg|opus|aac)$")) {
            fileName = fileName + ".m4a";
        }

        String cleanName = fileName.replaceAll("[^a-zA-Z0-9._\\s()\\[\\]-]", "_");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ - Create temp file in cache for FFmpeg processing
            File tempDir = new File(context.getCacheDir(), "SpatialFlow_output");
            if (!tempDir.exists()) tempDir.mkdirs();

            File tempFile = new File(tempDir, cleanName);
            Log.d(TAG, "Temp output file for processing: " + tempFile.getAbsolutePath());
            return tempFile;
        } else {
            // Android 9 and below - Direct file access to Downloads/SpatialFlow
            File downloadsDir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "SpatialFlow");
            if (!downloadsDir.exists()) downloadsDir.mkdirs();

            File outputFile = new File(downloadsDir, cleanName);
            Log.d(TAG, "Output file (legacy): " + outputFile.getAbsolutePath());
            return outputFile;
        }
    }

    public static void scanFile(Context context, File file) {
        try {
            publishFile(context, file);
        } catch (IOException e) {
            Log.e(TAG, "scanFile failed", e);
        }
    }

    public static Uri publishFile(Context context, File file) throws IOException {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".webm")) {
            throw new IOException("WebM audio must be remuxed to Ogg before publishing");
        }
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            throw new IOException("MP4 video must be remuxed to audio-only M4A before publishing");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return copyToMediaStore(context, file);
        } else {
            if (!file.isFile() || file.length() == 0) throw new IOException("Audio file is empty");
            Uri uri = Uri.fromFile(file);
            context.sendBroadcast(new android.content.Intent(
                    android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, uri));
            return uri;
        }
    }

    private static Uri copyToMediaStore(Context context, File sourceFile) throws IOException {
        if (!sourceFile.isFile() || sourceFile.length() == 0) {
            throw new IOException("Audio file is empty: " + sourceFile.getName());
        }

        // Get clean metadata from filename
        String nameWithoutExtension = sourceFile.getName();
        int extensionIndex = nameWithoutExtension.lastIndexOf('.');
        if (extensionIndex > 0) nameWithoutExtension = nameWithoutExtension.substring(0, extensionIndex);
        nameWithoutExtension = nameWithoutExtension.replaceFirst(" \\[[^\\]]+\\]$", "");

        // Split by " - " to get Title and Artist
        String title = nameWithoutExtension;
        String artist = "Unknown Artist";
        if (nameWithoutExtension.contains(" - ")) {
            String[] parts = nameWithoutExtension.split(" - ", 2);
            title = parts[0].trim();
            artist = parts[1].trim();
        }

        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, sourceFile.getName());
        values.put(MediaStore.Audio.Media.TITLE, title);
        values.put(MediaStore.Audio.Media.ARTIST, artist);
        values.put(MediaStore.Audio.Media.IS_MUSIC, 1);
        
        String extension = sourceFile.getName().substring(sourceFile.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mimeType;
        switch (extension) {
            case "mp3": mimeType = "audio/mpeg"; break;
            case "ogg": mimeType = "audio/ogg"; break;
            case "opus": mimeType = "audio/opus"; break;
            case "aac": mimeType = "audio/aac"; break;
            default: mimeType = "audio/mp4";
        }
        values.put(MediaStore.Audio.Media.MIME_TYPE, mimeType);

        // Save under Music/SpatialFlow folder
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/SpatialFlow");
            values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        }

        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        Uri itemUri = resolver.insert(collection, values);

        if (itemUri == null) {
            throw new IOException("Failed to create MediaStore entry");
        }

        try (InputStream in = new java.io.FileInputStream(sourceFile);
             OutputStream out = resolver.openOutputStream(itemUri)) {

            if (out == null) {
                throw new IOException("Failed to open MediaStore output stream");
            }

            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }

            out.flush();
        } catch (IOException | RuntimeException e) {
            resolver.delete(itemUri, null, null);
            throw e;
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear();
                values.put(MediaStore.Audio.Media.IS_PENDING, 0);
                if (resolver.update(itemUri, values, null, null) == 0) {
                    throw new IOException("Failed to publish downloaded audio");
                }
            }

            Log.d(TAG, "File copied to MediaStore successfully: Music/SpatialFlow/" + sourceFile.getName());
            return itemUri;
        } catch (IOException | RuntimeException e) {
            resolver.delete(itemUri, null, null);
            throw e;
        }
    }

    private static String getFileName(Context context, Uri uri) {
        String name = null;

        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME);
                    name = cursor.getString(nameIndex);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error getting filename: " + e.getMessage());
            }
        }

        if (name == null) {
            name = uri.getLastPathSegment();
        }

        return name != null ? name : "audio.m4a";
    }
}
