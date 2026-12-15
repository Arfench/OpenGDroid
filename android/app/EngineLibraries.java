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

    /** Directory under {@code filesDir} the libraries are unpacked into. */
    private static final String DIR_NAME = "engine-lib";

    /** Package whose native library directory the engine used to be borrowed from. */
    private static final String GDROID_PACKAGE = "com.gmodvr.flat";

    /**
     * One published archive: the ABI it serves, what it holds, and what proves it intact.
     *
     * <p>There are two sets because the engine modules come from two GDroid releases: 0.1.31 is
     * the arm64 build and 0.1.30 is the armv7 one. They are not interchangeable — besides being
     * different machine code, the 32-bit set carries the {@code libaaudio.so} stub that the
     * API 25 patch added. A single manifest cannot describe both, so each ABI has its own.
     */
    private static final class Set {
        final String abi;
        final String url;
        final String sha256;
        final long archiveSize;
        final String archiveName;
        final String zipPrefix;
        final String[][] files;

        Set(String abi, String url, String sha256, long archiveSize, String archiveName,
                String zipPrefix, String[][] files) {
            this.abi = abi;
            this.url = url;
            this.sha256 = sha256;
            this.archiveSize = archiveSize;
            this.archiveName = archiveName;
            this.zipPrefix = zipPrefix;
            this.files = files;
        }

        long expectedBytes() {
            long total = 0;
            for (String[] row : files) {
                total += Long.parseLong(row[1]);
            }
            return total;
        }

        int fileCount() {
            return files.length;
        }

        /** Libraries that are absent or the wrong size in {@code dir}. */
        List<String> missing(File dir) {
            List<String> out = new ArrayList<String>();
            for (String[] row : files) {
                File file = new File(dir, row[0]);
                if (!file.isFile() || file.length() != Long.parseLong(row[1])) {
                    out.add(row[0]);
                }
            }
            return out;
        }
    }

    /**
     * The set for the ABI this process is running as, or null when there is none.
     *
     * <p>Bitness of the process is what decides. The list of ABIs the hardware supports is the
     * wrong question: an arm64 phone that launched this app in a 32-bit process still reports
     * {@code arm64-v8a} in {@code SUPPORTED_ABIS}, and the arm64 archive would be accepted only
     * to be refused by the loader with "is 64-bit instead of 32-bit".
     */
    private static Set currentSet() {
        if (android.os.Build.SUPPORTED_ABIS == null) {
            return null;
        }
        List<String> supported = java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS);
        if (android.os.Process.is64Bit()) {
            return supported.contains(SET_ARM64.abi) ? SET_ARM64 : null;
        }
        return supported.contains(SET_ARMV7.abi) ? SET_ARMV7 : null;
    }

    /** True when this process can load one of the published archives. */
    public static boolean abiSupported() {
        return currentSet() != null;
    }

    /** Archive URL for the current process ABI, or null when there is no set for it. */
    public static String releaseUrl() {
        Set set = currentSet();
        return set == null ? null : set.url;
    }

    /** GDroid 0.1.31, arm64-v8a. */
    private static final Set SET_ARM64 = new Set(
            "arm64-v8a",
            "https://github.com/Arfench/OpenGDroid/releases/download/"
                    + "engine-libs-0.1.31-arm64/gdroid-0.1.31-arm64-libs.zip",
            "c4f36ec403abc7fa1a82e49a5bb74804c6731ed4068b167ef32e36b1454ee2e7",
            31688978L,
            "gdroid-0.1.31-arm64-libs.zip",
            "lib/arm64-v8a/",
            new String[][] {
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
            });

    /** GDroid 0.1.30, armeabi-v7a, including the libaaudio.so stub from the API 25 patch. */
    private static final Set SET_ARMV7 = new Set(
            "armeabi-v7a",
            "https://github.com/Arfench/OpenGDroid/releases/download/"
                    + "engine-libs-0.1.30-armv7/gdroid-0.1.30-armv7-libs.zip",
            "17a3f02f13979fff79d9edadc7f94e933cbe721afa24c1a0af0635beca8d78f5",
            31660447L,
            "gdroid-0.1.30-armv7-libs.zip",
            "lib/armeabi-v7a/",
            new String[][] {
                {"libGameUI.so", "2974496"},
                {"libSDL2.so", "699184"},
                {"libServerBrowser.so", "1332952"},
                {"libaaudio.so", "7848"},
                {"libc++_shared.so", "872872"},
                {"libclient.so", "14357952"},
                {"libdatacache.so", "327540"},
                {"libengine.so", "8893684"},
                {"libfilesystem_stdio.so", "442784"},
                {"libinputsystem.so", "116968"},
                {"liblauncher.so", "349124"},
                {"liblua_shared.so", "1795036"},
                {"libmaterialsystem.so", "876752"},
                {"libopenxr_loader.so", "824672"},
                {"libphonon.so", "6744528"},
                {"libscenefilecache.so", "93512"},
                {"libserver.so", "13974480"},
                {"libshaderapidx9.so", "553992"},
                {"libsoundemittersystem.so", "158672"},
                {"libstdshader_dx9.so", "652604"},
                {"libsteam_api.so", "6052"},
                {"libstudiorender.so", "634312"},
                {"libtier0.so", "113196"},
                {"libtogl.so", "773112"},
                {"libvaudio_minimp3.so", "105800"},
                {"libvaudio_opus.so", "580820"},
                {"libvaudio_speex.so", "140088"},
                {"libvgui2.so", "268888"},
                {"libvguimatsurface.so", "1631164"},
                {"libvideo_services.so", "91216"},
                {"libvphysics.so", "1068288"},
                {"libvrxr.so", "339264"},
                {"libvstdlib.so", "173860"},
                {"libvtex_dll.so", "829928"},
                {"libzstd-jni-1.5.7-6.so", "478512"},
            });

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

        Set set = currentSet();
        if (set == null) {
            Log.e(TAG, "EngineLibraries: нет набора под этот процесс, ABI: "
                    + java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS));
            return false;
        }
        Log.i(TAG, "EngineLibraries: готового набора нет, скачиваю " + set.url);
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

    /** Uncompressed size of a complete set for this process ABI. */
    public static long expectedBytes() {
        Set set = currentSet();
        return set == null ? 0 : set.expectedBytes();
    }

    /** Number of libraries a complete set holds for this process ABI. */
    public static int fileCount() {
        Set set = currentSet();
        return set == null ? 0 : set.fileCount();
    }

    /** Libraries that are absent or the wrong size in {@code dir}. */
    public static List<String> missing(File dir) {
        Set set = currentSet();
        return set == null ? new ArrayList<String>() : set.missing(dir);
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
     * set's SHA-256, unpacked into a sibling directory and renamed into place, so an
     * interrupted run never leaves a half-populated set behind.
     */
    public static void download(Context context, Progress progress) throws IOException {
        Set set = currentSet();
        if (set == null) {
            throw new IOException("нет набора библиотек для этого процесса");
        }
        File archive = new File(context.getCacheDir(), set.archiveName);
        try {
            fetch(set, archive, progress);

            if (progress != null) {
                progress.onProgress("проверка архива", 86);
            }
            String actual = sha256(archive);
            if (!set.sha256.equals(actual)) {
                throw new IOException("SHA-256 архива не совпал: " + actual);
            }

            unpack(set, archive, directory(context), progress);
        } finally {
            if (archive.exists() && !archive.delete()) {
                Log.w(TAG, "EngineLibraries: не удалось удалить " + archive);
            }
        }
    }

    /** Streams the set's archive into {@code target}, following GitHub's redirect to the CDN. */
    private static void fetch(Set set, File target, Progress progress) throws IOException {
        String current = set.url;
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
                total = set.archiveSize;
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

    /** Unpacks the set's members of {@code archive} into {@code dir}. */
    private static void unpack(Set set, File archive, File dir, Progress progress)
            throws IOException {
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
                if (entry.isDirectory() || !name.startsWith(set.zipPrefix)) {
                    zip.closeEntry();
                    continue;
                }
                String member = name.substring(set.zipPrefix.length());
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
