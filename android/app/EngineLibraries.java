package com.opengdroid.app;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Fetches the Source engine libraries this app does not ship with.
 *
 * <p>The engine modules live inside the original GDroid package. Reading them from another
 * package's {@code nativeLibraryDir} only works while the platform lets this process map
 * files out of it, which is not guaranteed — on a device without root the loader refuses and
 * the launch dies inside {@code dlopen} with a message that names nothing useful.
 *
 * <p>So the libraries are also published as a release asset and kept in this app's own
 * {@code filesDir}. {@code dlopen} of a file under the app home directory is permitted on
 * every supported API level; only {@code execve} is restricted from Android 10 on, and that
 * is not what the loader does. The download is verified against the archive digest and every
 * member is checked by name and size, so a truncated or substituted archive is rejected
 * before anything is unpacked.
 */
public final class EngineLibraries {
    private static final String TAG = "OpenGDroid";

    /** Release asset holding the engine libraries for GDroid 0.1.31, arm64-v8a. */
    public static final String RELEASE_URL =
            "https://github.com/Arfench/OpenGDroid/releases/download/"
                    + "engine-libs-0.1.31-arm64/gdroid-0.1.31-arm64-libs.zip";

    /** SHA-256 of the archive, published in the release body. */
    public static final String ARCHIVE_SHA256 =
            "c4f36ec403abc7fa1a82e49a5bb74804c6731ed4068b167ef32e36b1454ee2e7";

    /** Size of the archive, used to report progress before the headers arrive. */
    public static final long ARCHIVE_SIZE = 31688978L;

    private static final String ARCHIVE_NAME = "gdroid-0.1.31-arm64-libs.zip";

    /** Directory under {@code filesDir} the libraries are unpacked into. */
    private static final String DIR_NAME = "engine-lib";

    /** Path prefix of the members inside the archive. */
    private static final String ZIP_PREFIX = "lib/arm64-v8a/";

    /** ABI the published archive holds. */
    private static final String ARCHIVE_ABI = "arm64-v8a";

    /**
     * True when this process can load the published archive.
     *
     * <p>The release asset is arm64-v8a only. A 32-bit process would download 30 MB, unpack it
     * and then fail in {@code dlopen} with "is 64-bit instead of 32-bit" — a message that points
     * at the loader rather than at the missing 32-bit package.
     *
     * <p>The list of ABIs the hardware supports is the wrong question: an arm64 phone that
     * launched this app in a 32-bit process still reports {@code arm64-v8a} in
     * {@code SUPPORTED_ABIS}, and the archive would be accepted only to be refused by the loader.
     * What matters is the bitness of the process that will call {@code dlopen}.
     */
    public static boolean abiSupported() {
        return android.os.Process.is64Bit()
                && android.os.Build.SUPPORTED_ABIS != null
                && java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains(ARCHIVE_ABI);
    }

    /**
     * Every library in the archive, with its uncompressed size.
     *
     * <p>The size is the identity check: hashing 72 MB on every launch would cost more than
     * the launch saves, and the archive digest already covers the bytes at the point they
     * enter the device.
     */
    private static final String[][] FILES = {
        {"libGameUI.so", "4419656"},
        {"libSDL2.so", "1029656"},
        {"libServerBrowser.so", "1765744"},
        {"libc++_shared.so", "1292904"},
        {"libclient.so", "14628376"},
        {"libdatacache.so", "514440"},
        {"libengine.so", "8267400"},
        {"libfilesystem_stdio.so", "666632"},
        {"libinputsystem.so", "201136"},
        {"liblauncher.so", "495944"},
        {"liblua_shared.so", "2509168"},
        {"libmaterialsystem.so", "1344408"},
        {"libopenxr_loader.so", "1662344"},
        {"libphonon.so", "7032352"},
        {"libscenefilecache.so", "166944"},
        {"libserver.so", "14700208"},
        {"libshaderapidx9.so", "824320"},
        {"libsoundemittersystem.so", "267520"},
        {"libstdshader_dx9.so", "969648"},
        {"libsteam_api.so", "8472"},
        {"libstudiorender.so", "759912"},
        {"libtier0.so", "186776"},
        {"libtogl.so", "1016368"},
        {"libvaudio_minimp3.so", "176824"},
        {"libvaudio_opus.so", "352152"},
        {"libvaudio_speex.so", "239112"},
        {"libvgui2.so", "427248"},
        {"libvguimatsurface.so", "2412976"},
        {"libvideo_services.so", "164944"},
        {"libvphysics.so", "1478784"},
        {"libvrxr.so", "403440"},
        {"libvstdlib.so", "288408"},
        {"libvtex_dll.so", "1208848"},
        {"libzstd-jni-1.5.7-6.so", "603960"},
    };

    /** Package whose native library directory the engine used to be borrowed from. */
    private static final String GDROID_PACKAGE = "com.gmodvr.flat";

    /**
     * Makes a loadable set available before the engine starts, downloading it if needed.
     *
     * <p>Called from {@code GameActivity.onCreate}, before SDL takes the surface, so a device
     * without a readable copy of the engine modules fails here with a reason instead of inside
     * {@code dlopen}. Returns true when a set is ready; false when neither the download nor the
     * installed GDroid package produced one.
     *
     * <p>The download runs on the calling thread on purpose: the activity has no interactive
     * surface yet, and starting the engine against a half-fetched set would fail later with a
     * worse message. Progress goes to the log.
     */
    public static boolean ensureAvailable(Context context) {
        if (readyDirectory(context) != null) {
            return true;
        }
        String gdroid = gdroidLibraryDir(context);
        if (gdroid != null && loads(gdroid)) {
            Log.i(TAG, "EngineLibraries: используем библиотеки из " + gdroid);
            return true;
        }

        Log.i(TAG, "EngineLibraries: готового набора нет, скачиваю " + RELEASE_URL);
        if (!abiSupported()) {
            Log.e(TAG, "EngineLibraries: архив собран только под " + ARCHIVE_ABI
                    + ", а устройство: " + java.util.Arrays.toString(
                            android.os.Build.SUPPORTED_ABIS));
            return false;
        }
        try {
            download(context, new Progress() {
                private int lastPercent = -1;

                @Override
                public void onProgress(String stage, int percent) {
                    // Log on every tenth of the way rather than per chunk.
                    if (percent >= lastPercent + 10 || percent == 100) {
                        lastPercent = percent;
                        Log.i(TAG, "EngineLibraries: " + stage + " " + percent + "%");
                    }
                }
            });
        } catch (Throwable e) {
            Log.e(TAG, "EngineLibraries: скачивание не удалось: " + e);
            return false;
        }
        return readyDirectory(context) != null;
    }

    /** Download progress, reported on a background thread. */
    public interface Progress {
        /** @param stage human-readable step, already localized */
        void onProgress(String stage, int percent);
    }

    private EngineLibraries() {
    }

    /** Where the downloaded libraries are kept. */
    public static File directory(Context context) {
        return new File(context.getFilesDir(), DIR_NAME);
    }

    /** Uncompressed size of a complete set. */
    public static long expectedBytes() {
        long total = 0;
        for (String[] row : FILES) {
            total += Long.parseLong(row[1]);
        }
        return total;
    }

    /** Number of libraries a complete set holds. */
    public static int fileCount() {
        return FILES.length;
    }

    /** Libraries that are absent or the wrong size in {@code dir}. */
    public static List<String> missing(File dir) {
        List<String> out = new ArrayList<String>();
        for (String[] row : FILES) {
            File file = new File(dir, row[0]);
            if (!file.isFile() || file.length() != Long.parseLong(row[1])) {
                out.add(row[0]);
            }
        }
        return out;
    }

    /** True when every library is present with the expected size. */
    public static boolean complete(File dir) {
        return missing(dir).isEmpty();
    }

    /** The downloaded directory when it holds a complete set, otherwise null. */
    public static File readyDirectory(Context context) {
        // The unpacked set is the arm64 archive; a 32-bit process cannot map it, so treating it
        // as ready would only move the failure into dlopen.
        if (!abiSupported()) {
            return null;
        }
        File dir = directory(context);
        return complete(dir) ? dir : null;
    }

    /**
     * Native library directory of the installed GDroid, or null when it is absent.
     *
     * <p>Presence does not mean loadable: the loader decides, and {@link #probe} asks it.
     */
    public static String gdroidLibraryDir(Context context) {
        try {
            return context.getPackageManager()
                    .getApplicationInfo(GDROID_PACKAGE, 0).nativeLibraryDir;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Candidate directories for the engine's {@code APP_LIB_PATH}, best first.
     *
     * <p>This app's own directory comes first because it always exists and holds
     * {@code libopengdroid.so}; then the downloaded set; then GDroid's directory, which may
     * be unreadable. The core picks the first candidate that holds every entry library.
     */
    public static String candidates(Context context) {
        StringBuilder out = new StringBuilder(context.getApplicationInfo().nativeLibraryDir);
        File ready = readyDirectory(context);
        if (ready != null) {
            out.append(':').append(ready.getAbsolutePath());
        }
        String gdroid = gdroidLibraryDir(context);
        if (gdroid != null) {
            out.append(':').append(gdroid);
        }
        return out.toString();
    }

    /**
     * Asks the loader whether a directory is actually usable, by mapping its entry libraries.
     *
     * <p>This is the only honest answer: a directory can be listed and still be refused at
     * {@code dlopen}, which is exactly the failure this class exists to route around. A
     * failed probe maps nothing, so a later attempt from another directory is not poisoned
     * by a duplicate soname.
     */
    public static boolean loads(String dir) {
        if (dir == null) {
            return false;
        }
        String json = com.opengdroid.core.Core.engineProbe(dir);
        boolean ok = json != null && json.contains("\"all_loaded\":true");
        if (!ok) {
            Log.w(TAG, "EngineLibraries: " + dir + " не грузится: " + json);
        }
        return ok;
    }

    /**
     * Downloads and unpacks the libraries into {@link #directory(Context)}.
     *
     * <p>The archive is fetched to the cache directory, checked against
     * {@link #ARCHIVE_SHA256}, unpacked into a sibling directory and renamed into place, so an
     * interrupted run never leaves a half-populated set behind.
     */
    public static void download(Context context, Progress progress) throws IOException {
        File archive = new File(context.getCacheDir(), ARCHIVE_NAME);
        try {
            fetch(RELEASE_URL, archive, progress);

            if (progress != null) {
                progress.onProgress("проверка архива", 86);
            }
            String actual = sha256(archive);
            if (!ARCHIVE_SHA256.equals(actual)) {
                throw new IOException("SHA-256 архива не совпал: " + actual);
            }

            unpack(archive, directory(context), progress);
        } finally {
            if (archive.exists() && !archive.delete()) {
                Log.w(TAG, "EngineLibraries: не удалось удалить " + archive);
            }
        }
    }

    /** Streams {@code url} into {@code target}, following GitHub's redirect to the CDN. */
    private static void fetch(String url, File target, Progress progress) throws IOException {
        String current = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(current).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "OpenGDroid");
            connection.setRequestProperty("Accept", "application/octet-stream");

            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IOException("редирект без Location");
                }
                current = location;
                continue;
            }
            if (code != 200) {
                connection.disconnect();
                throw new IOException("HTTP " + code + " для " + current);
            }

            long total = connection.getContentLength();
            if (total <= 0) {
                total = ARCHIVE_SIZE;
            }
            InputStream in = connection.getInputStream();
            try {
                OutputStream out = new FileOutputStream(target);
                try {
                    byte[] buffer = new byte[65536];
                    long done = 0;
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                        done += read;
                        if (progress != null) {
                            progress.onProgress("скачивание", (int) (done * 85 / total));
                        }
                    }
                } finally {
                    out.close();
                }
            } finally {
                in.close();
                connection.disconnect();
            }
            return;
        }
        throw new IOException("слишком много редиректов");
    }

    /** Unpacks the {@code lib/arm64-v8a} members of {@code archive} into {@code dir}. */
    private static void unpack(File archive, File dir, Progress progress) throws IOException {
        File pending = new File(dir.getAbsolutePath() + ".pending");
        deleteTree(pending);
        if (!pending.mkdirs() && !pending.isDirectory()) {
            throw new IOException("не удалось создать " + pending);
        }

        int written = 0;
        ZipInputStream zip = new ZipInputStream(new FileInputStream(archive));
        try {
            byte[] buffer = new byte[65536];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith(ZIP_PREFIX)) {
                    zip.closeEntry();
                    continue;
                }
                String member = name.substring(ZIP_PREFIX.length());
                if (member.isEmpty() || member.indexOf('/') >= 0) {
                    zip.closeEntry();
                    continue;
                }
                File out = new File(pending, member);
                OutputStream stream = new FileOutputStream(out);
                try {
                    int read;
                    while ((read = zip.read(buffer)) > 0) {
                        stream.write(buffer, 0, read);
                    }
                } finally {
                    stream.close();
                }
                out.setReadable(true, false);
                // The loader maps it executable; without this bit dlopen fails with EACCES.
                out.setExecutable(true, false);
                written++;
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }

        List<String> missing = missing(pending);
        if (!missing.isEmpty()) {
            deleteTree(pending);
            throw new IOException("в архиве нет " + missing.size() + " библиотек, например "
                    + missing.get(0));
        }

        deleteTree(dir);
        if (!pending.renameTo(dir)) {
            deleteTree(pending);
            throw new IOException("не удалось переименовать " + pending);
        }
        Log.i(TAG, "EngineLibraries: распаковано " + written + " библиотек в " + dir);
        if (progress != null) {
            progress.onProgress("готово", 100);
        }
    }

    /** Hex SHA-256 of a file, streamed. */
    public static String sha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IOException("SHA-256 недоступен: " + e);
        }
        InputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[262144];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        } finally {
            in.close();
        }
        StringBuilder out = new StringBuilder();
        for (byte b : digest.digest()) {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return out.toString();
    }

    /** Recursive delete; a missing path is not an error. */
    static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        if (!file.delete() && file.exists()) {
            Log.w(TAG, "EngineLibraries: не удалось удалить " + file);
        }
    }
}
