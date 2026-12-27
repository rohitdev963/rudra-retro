package com.rudra.retro;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Stages a single PS1 disc for the core's full-path interface. */
final class RetroChdStaging {
    static final long MAX_BYTES = 1536L * 1024 * 1024;
    private static final long MAX_CACHE_TOTAL_BYTES = 3072L * 1024 * 1024;
    private static final int MAX_CACHED_OTHERS = 4;
    private static final int HEADER_BYTES = 124;
    private static final int STAGING_BUFFER_BYTES = 512 * 1024;
    static final int BIN_PROBE_BYTES = 16 * 2352 + 64;
    private static final int TAIL_HASH_BYTES = 64 * 1024;
    private static final byte[] MAGIC = "MComprHD".getBytes(StandardCharsets.US_ASCII);

    interface ProgressListener {
        void onProgress(long copiedBytes, long totalBytes);
    }

    static final class Disc implements AutoCloseable {
        final File file;
        final File dataFile;
        final String hash;
        private final boolean deleteOnClose;

        Disc(File file, File dataFile, String hash) {
            this(file, dataFile, hash, true);
        }

        Disc(File file, File dataFile, String hash, boolean deleteOnClose) {
            this.file = file;
            this.dataFile = dataFile;
            this.hash = hash;
            this.deleteOnClose = deleteOnClose;
        }

        @Override public void close() {
            if (!deleteOnClose) return;
            file.delete();
            if (dataFile != null && !dataFile.equals(file)) dataFile.delete();
        }
    }

    /** Returns a previously staged disc only when the SAF source revision is known and unchanged. */
    static synchronized Disc cached(File directory, String sourceRevision, long expectedSize, boolean bin) {
        if (sourceRevision == null || sourceRevision.isEmpty() || expectedSize <= 0) return null;
        String prefix = cachePrefix(sourceRevision);
        File metadata = new File(directory, prefix + ".meta");
        File image = new File(directory, prefix + (bin ? ".bin" : ".chd"));
        File cue = bin ? new File(directory, prefix + ".cue") : null;
        File content = image;
        try (DataInputStream input = new DataInputStream(new FileInputStream(metadata))) {
            if (!sourceRevision.equals(input.readUTF())) return null;
            String hash = input.readUTF();
            long cachedLength = input.readLong();
            int sectorSize = input.readInt();
            if (!hash.matches("[0-9a-f]{64}") || cachedLength != expectedSize
                    || content.length() != cachedLength || (bin && sectorSize != 2048 && sectorSize != 2352)
                    || (!bin && sectorSize != 0)) return null;
            if (bin) {
                byte[] header = new byte[BIN_PROBE_BYTES];
                try (DataInputStream data = new DataInputStream(new FileInputStream(image))) {
                    data.readFully(header);
                }
                if (binSectorSize(header) != sectorSize || cachedLength % sectorSize != 0) return null;
                if (sectorSize == 2352) validateRawSectors(header, header.length, 0);
                String track = binCueTrackMode(header, sectorSize);
                String expectedCue = "FILE \"" + image.getName() + "\" BINARY\n"
                        + "  TRACK 01 " + track + "\n    INDEX 01 00:00:00\n";
                if (!expectedCue.equals(readSmallText(cue, 512))) return null;
                metadata.setLastModified(System.currentTimeMillis());
                pruneCache(directory, prefix);
                return new Disc(cue, image, hash, false);
            }
            validateChdHeader(readHeader(image, HEADER_BYTES));
            metadata.setLastModified(System.currentTimeMillis());
            pruneCache(directory, prefix);
            return new Disc(image, null, hash, false);
        } catch (Exception invalidOrMissing) {
            return null;
        }
    }

    /** Stages once, then keeps a revision-validated PS1 disc cache in the app cache. */
    static synchronized Disc stageCached(InputStream source, File directory, String sourceRevision,
                                         long expectedSize, boolean bin, ProgressListener progress) throws IOException {
        Disc hit = cached(directory, sourceRevision, expectedSize, bin);
        if (hit != null) return hit;
        String cacheKey = (sourceRevision != null && !sourceRevision.isEmpty() && expectedSize > 0)
                ? cachePrefix(sourceRevision) : null;
        File cacheRoot = directory != null ? directory.getParentFile() : null;
        if (cacheRoot != null) {
            RetroCacheManager.makeRoomForDisc(cacheRoot, directory, cacheKey, Math.max(0L, expectedSize));
        }
        if (directory != null && directory.isDirectory()) {
            pruneCache(directory, cacheKey, Math.max(0L, expectedSize));
        }
        Disc staged = stage(source, directory, MAX_BYTES, bin, expectedSize, progress);
        File stagedData = bin ? staged.dataFile : staged.file;
        if (expectedSize > 0 && stagedData.length() != expectedSize) {
            staged.close();
            throw new IOException("The game file changed while it was being opened; refresh the Retro library and try again");
        }
        if (cacheKey == null) return staged;

        String prefix = cacheKey;
        File image = new File(directory, prefix + (bin ? ".bin" : ".chd"));
        File cue = bin ? new File(directory, prefix + ".cue") : null;
        File metadata = new File(directory, prefix + ".meta");
        deleteCacheEntry(prefix, directory);
        boolean moved = stagedData.renameTo(image);
        if (!moved) return staged;
        try {
            int sectorSize = 0;
            if (bin) {
                byte[] header = readHeader(image, BIN_PROBE_BYTES);
                sectorSize = binSectorSize(header);
                if (sectorSize == 0 || image.length() % sectorSize != 0)
                    throw new IOException("The PlayStation BIN layout could not be cached safely");
                if (sectorSize == 2352) validateRawSectors(header, header.length, 0);
                String track = binCueTrackMode(header, sectorSize);
                String cueText = "FILE \"" + image.getName() + "\" BINARY\n"
                        + "  TRACK 01 " + track + "\n    INDEX 01 00:00:00\n";
                writeFileAtomic(cue, cueText.getBytes(StandardCharsets.US_ASCII));
            } else {
                validateChdHeader(readHeader(image, HEADER_BYTES));
            }
            writeCacheMetadata(metadata, sourceRevision, staged.hash, image.length(), sectorSize);
            staged.close();
            pruneCache(directory, prefix);
            return new Disc(bin ? cue : image, bin ? image : null, staged.hash, false);
        } catch (IOException cacheFailure) {
            metadata.delete();
            if (cue != null) cue.delete();
            if (!image.renameTo(stagedData)) {
                staged.close();
                throw new IOException("Could not safely restore the staged PlayStation disc", cacheFailure);
            }
            return staged;
        }
    }

    private static String cachePrefix(String sourceRevision) {
        return "ps1-cache-" + sha256(sourceRevision.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest) {
                result.append(Character.forDigit((value >>> 4) & 15, 16));
                result.append(Character.forDigit(value & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static void writeFileAtomic(File destination, byte[] data) throws IOException {
        File parent = destination.getParentFile();
        File temporary = File.createTempFile("cue-tmp-", ".tmp", parent);
        boolean committed = false;
        try {
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                output.write(data);
                output.getFD().sync();
            }
            if (!temporary.renameTo(destination)) {
                File backup = null;
                if (destination.exists()) {
                    backup = new File(parent, destination.getName() + ".bak");
                    if (!destination.renameTo(backup)) {
                        throw new IOException("Could not replace " + destination.getName());
                    }
                }
                if (!temporary.renameTo(destination)) {
                    if (backup != null && backup.exists()) backup.renameTo(destination);
                    throw new IOException("Could not commit " + destination.getName());
                }
                if (backup != null && backup.exists()) backup.delete();
            }
            committed = true;
        } finally {
            if (!committed) temporary.delete();
        }
    }

    private static void writeCacheMetadata(File destination, String sourceRevision, String hash,
                                           long length, int sectorSize) throws IOException {
        File temporary = File.createTempFile("ps1-cache-meta-", ".tmp", destination.getParentFile());
        boolean written = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(temporary);
                 DataOutputStream output = new DataOutputStream(fos)) {
                output.writeUTF(sourceRevision);
                output.writeUTF(hash);
                output.writeLong(length);
                output.writeInt(sectorSize);
                output.flush();
                fos.getFD().sync();
            }
            if (!temporary.renameTo(destination)) throw new IOException("Could not commit the PS1 cache index");
            written = true;
        } finally {
            if (!written) temporary.delete();
        }
    }

    private static byte[] readHeader(File file, int length) throws IOException {
        byte[] header = new byte[length];
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            input.readFully(header);
        }
        return header;
    }

    private static String readSmallText(File file, int limit) throws IOException {
        if (file == null || !file.isFile() || file.length() > limit) return "";
        byte[] data = readHeader(file, (int) file.length());
        return new String(data, StandardCharsets.US_ASCII);
    }

    private static void deleteCacheEntry(String prefix, File directory) {
        for (String suffix : new String[]{".chd", ".bin", ".cue", ".meta"})
            new File(directory, prefix + suffix).delete();
    }

    private static void pruneCache(File directory, String keepPrefix) {
        pruneCache(directory, keepPrefix, 0L);
    }

    private static void pruneCache(File directory, String keepPrefix, long reservedBytes) {
        File[] files = directory.listFiles();
        if (files == null) return;
        boolean hasKeep = keepPrefix != null && !keepPrefix.isEmpty();
        long now = System.currentTimeMillis();
        java.util.List<File> metas = new java.util.ArrayList<>();
        java.util.Set<String> validMetaPrefixes = new java.util.HashSet<>();
        long keptBytes = (hasKeep ? dataSizeForPrefix(directory, keepPrefix) : 0L) + Math.max(0L, reservedBytes);
        for (File file : files) {
            String name = file.getName();
            if (name.startsWith("ps1-cache-") && name.endsWith(".meta")) {
                String prefix = name.substring(0, name.length() - ".meta".length());
                validMetaPrefixes.add(prefix);
                if (!hasKeep || !name.startsWith(keepPrefix)) {
                    metas.add(file);
                }
            }
        }
        for (File file : files) {
            String name = file.getName();
            if (!file.isFile()) continue;
            if (name.startsWith("ps1-cache-")) {
                if (name.endsWith(".tmp")) {
                    if (now - file.lastModified() > 300_000L) file.delete();
                    continue;
                }
                int dot = name.lastIndexOf('.');
                String prefix = dot > 0 ? name.substring(0, dot) : name;
                if ((!hasKeep || !prefix.equals(keepPrefix)) && !validMetaPrefixes.contains(prefix)
                        && (hasKeep || now - file.lastModified() > 300_000L)) {
                    file.delete();
                }
            } else if (name.startsWith("ps1-") && (now - file.lastModified() > 3_600_000L
                    || (hasKeep && now - file.lastModified() > 300_000L))) {
                file.delete();
            }
        }
        metas.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        int keptOthers = 0;
        for (File meta : metas) {
            String name = meta.getName();
            String prefix = name.substring(0, name.length() - ".meta".length());
            long size = dataSizeForPrefix(directory, prefix);
            if (keptOthers < MAX_CACHED_OTHERS && keptBytes + size <= MAX_CACHE_TOTAL_BYTES) {
                keptOthers++;
                keptBytes += size;
            } else if (hasKeep || now - meta.lastModified() > 300_000L) {
                deleteCacheEntry(prefix, directory);
            }
        }
    }

    /** Opens a local file:// or uploaded PS1 disc without copying hundreds of megabytes. */
    static Disc prepareLocalDisc(File localFile, File cacheDirectory, boolean bin) throws IOException {
        if (localFile == null || !localFile.isFile()) throw new IOException("Could not find the PlayStation disc");
        long length = localFile.length();
        if (length <= 0 || length > MAX_BYTES) throw new IOException("PlayStation disc size is unsupported");
        if (bin) {
            if (!cacheDirectory.isDirectory() && !cacheDirectory.mkdirs() && !cacheDirectory.isDirectory())
                throw new IOException("PlayStation disc cache is unavailable");
            byte[] header = readHeader(localFile, BIN_PROBE_BYTES);
            int sectorSize = binSectorSize(header);
            if (sectorSize == 0 || length % sectorSize != 0)
                throw new IOException("This BIN is not a recognized PlayStation data disc");
            if (sectorSize == 2352) validateRawSectors(header, header.length, 0);
            // Use a distinct prefix so pruneCache() never deletes active local/uploaded BIN cue descriptors.
            String prefix = "local-cue-" + sha256(("local:" + localFile.getAbsolutePath() + ":" + length).getBytes(StandardCharsets.UTF_8));
            File cue = new File(cacheDirectory, prefix + ".cue");
            String track = binCueTrackMode(header, sectorSize);
            String cueText = "FILE \"" + localFile.getAbsolutePath() + "\" BINARY\n"
                    + "  TRACK 01 " + track + "\n    INDEX 01 00:00:00\n";
            if (!cueText.equals(readSmallText(cue, 2048))) {
                writeFileAtomic(cue, cueText.getBytes(StandardCharsets.US_ASCII));
            }
            return new Disc(cue, localFile, fastFileHash(localFile, header), false);
        }
        byte[] header = readHeader(localFile, HEADER_BYTES);
        validateChdHeader(header);
        return new Disc(localFile, null, fastFileHash(localFile, header), false);
    }

    static String fastLocalHash(File file, boolean bin) throws IOException {
        byte[] header = readHeader(file, bin ? BIN_PROBE_BYTES : HEADER_BYTES);
        return fastFileHash(file, header);
    }

    static String cachedHash(File directory, String sourceRevision) {
        if (directory == null || sourceRevision == null || sourceRevision.isEmpty()) return null;
        File metadata = new File(directory, cachePrefix(sourceRevision) + ".meta");
        if (!metadata.isFile()) return null;
        try (DataInputStream input = new DataInputStream(new FileInputStream(metadata))) {
            if (!sourceRevision.equals(input.readUTF())) return null;
            String hash = input.readUTF();
            return hash.matches("[0-9a-f]{64}") ? hash : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String fastFileHash(File file, byte[] header) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
        digest.update(header);
        long len = file.length();
        byte[] tail = new byte[(int) Math.min(TAIL_HASH_BYTES, len)];
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
            if (len > tail.length) raf.seek(len - tail.length);
            raf.readFully(tail);
        }
        digest.update(tail);
        digest.update(Long.toString(len).getBytes(StandardCharsets.US_ASCII));
        StringBuilder out = new StringBuilder(64);
        for (byte value : digest.digest()) {
            out.append(Character.forDigit((value >>> 4) & 15, 16));
            out.append(Character.forDigit(value & 15, 16));
        }
        return out.toString();
    }

    private static long dataSizeForPrefix(File directory, String prefix) {
        File chd = new File(directory, prefix + ".chd");
        if (chd.isFile()) return chd.length();
        File bin = new File(directory, prefix + ".bin");
        return bin.isFile() ? bin.length() : 0L;
    }

    static Disc stage(InputStream source, File directory) throws IOException {
        return stage(source, directory, MAX_BYTES);
    }

    static Disc stage(InputStream source, File directory, long limit) throws IOException {
        return stage(source, directory, limit, false);
    }

    static Disc stageBin(InputStream source, File directory) throws IOException {
        return stage(source, directory, MAX_BYTES, true);
    }

    static int binSectorSize(byte[] header) {
        if (header.length < BIN_PROBE_BYTES) return 0;
        if (header[0] == 0 && header[11] == 0) {
            boolean sync = true;
            for (int i = 1; i < 11; i++) sync &= header[i] == (byte) 0xff;
            int mode = header[16 * 2352 + 15];
            if (sync && (mode == 1 || mode == 2)) {
                int dataOffset = mode == 1 ? 16 : 24;
                if (playStationDescriptor(header, 16 * 2352 + dataOffset)
                        || segaCdDescriptor(header, header[15] == 2 ? 24 : 16)) return 2352;
            }
        }
        return playStationDescriptor(header, 16 * 2048) || segaCdDescriptor(header, 0) ? 2048 : 0;
    }

    private static boolean segaCdDescriptor(byte[] header, int offset) {
        if (offset < 0 || offset + 16 > header.length) return false;
        String sig = new String(header, offset, 16, StandardCharsets.US_ASCII);
        return sig.startsWith("SEGADISCSYSTEM") || sig.startsWith("SEGABOOTDISC") || sig.startsWith("SEGA MEGA-CD");
    }

    private static String binCueTrackMode(byte[] header, int sectorSize) {
        if (sectorSize != 2352) return "MODE1/2048";
        int mode = header != null && header.length > 16 * 2352 + 15 ? (header[16 * 2352 + 15] & 0xff) : 1;
        return mode == 2 ? "MODE2/2352" : "MODE1/2352";
    }

    private static boolean playStationDescriptor(byte[] header, int offset) {
        return header[offset] == 1 && header[offset + 6] == 1
                && "CD001".equals(new String(header, offset + 1, 5, StandardCharsets.US_ASCII))
                && "PLAYSTATION".equals(new String(header, offset + 8, 11, StandardCharsets.US_ASCII));
    }

    private static void validateRawSectors(byte[] bytes, int count, long position) throws IOException {
        int sectorOffset = (int) (position % 2352);
        for (int i = 0; i < count;) {
            if (sectorOffset >= 16) {
                i += 2352 - sectorOffset;
                sectorOffset = 0;
                continue;
            }
            int value = bytes[i++] & 0xff;
            boolean invalidSync = sectorOffset < 12
                    && value != (sectorOffset == 0 || sectorOffset == 11 ? 0 : 0xff);
            if (invalidSync || (sectorOffset == 15 && value != 1 && value != 2))
                throw new IOException("This BIN contains a non-data sector. Use a CHD made from the original CUE to preserve all tracks.");
            sectorOffset++;
        }
    }

    private static Disc stage(InputStream source, File directory, long limit, boolean bin) throws IOException {
        return stage(source, directory, limit, bin, 0L, null);
    }

    private static Disc stage(InputStream source, File directory, long limit, boolean bin,
                              long expectedSize, ProgressListener progress) throws IOException {
        if (source == null) throw new IOException("Could not open the PlayStation disc");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("PlayStation disc cache is unavailable");
        DataInputStream input = new DataInputStream(source);
        byte[] header = new byte[bin ? BIN_PROBE_BYTES : HEADER_BYTES];
        input.readFully(header);
        int sectorSize = bin ? binSectorSize(header) : 0;
        if (bin) {
            if (sectorSize == 0) throw new IOException("This BIN is not a recognized PlayStation or Sega CD data disc");
            if (sectorSize == 2352) validateRawSectors(header, header.length, 0);
        } else {
            validateChdHeader(header);
        }
        if (limit <= header.length) throw new IOException("PlayStation disc exceeds the staging limit");
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
        File file = File.createTempFile("ps1-", bin ? ".bin" : ".chd", directory);
        File cueFile = null;
        boolean complete = false;
        try {
            long length = header.length;
            byte[] tailRing = new byte[TAIL_HASH_BYTES];
            int tailLen = Math.min(header.length, TAIL_HASH_BYTES);
            System.arraycopy(header, header.length - tailLen, tailRing, 0, tailLen);
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(header);
                digest.update(header);
                byte[] buffer = new byte[STAGING_BUFFER_BYTES];
                long lastReported = 0L;
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Disc loading cancelled");
                    long pos = length;
                    if ((length += count) > limit) throw new IOException("PlayStation disc exceeds the staging limit");
                    if (bin && sectorSize == 2352) validateRawSectors(buffer, count, pos);
                    output.write(buffer, 0, count);
                    if (count >= TAIL_HASH_BYTES) {
                        System.arraycopy(buffer, count - TAIL_HASH_BYTES, tailRing, 0, TAIL_HASH_BYTES);
                        tailLen = TAIL_HASH_BYTES;
                    } else {
                        int keep = Math.min(tailLen, TAIL_HASH_BYTES - count);
                        if (keep > 0) System.arraycopy(tailRing, tailLen - keep, tailRing, 0, keep);
                        System.arraycopy(buffer, 0, tailRing, keep, count);
                        tailLen = keep + count;
                    }
                    if (progress != null && (length - lastReported >= 4 * 1024 * 1024 || (expectedSize > 0 && length >= expectedSize))) {
                        lastReported = length;
                        progress.onProgress(length, expectedSize);
                    }
                }
                if (length == header.length) throw new IOException("Disc data is missing");
                if (bin && length % sectorSize != 0) throw new IOException("PlayStation BIN has an incomplete sector");
            }
            digest.update(tailRing, 0, tailLen);
            digest.update(Long.toString(length).getBytes(StandardCharsets.US_ASCII));
            StringBuilder hash = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hash.append(Character.forDigit((value >>> 4) & 15, 16));
                hash.append(Character.forDigit(value & 15, 16));
            }
            File loadFile = file;
            if (bin) {
                cueFile = File.createTempFile("ps1-", ".cue", directory);
                String track = binCueTrackMode(header, sectorSize);
                String cue = "FILE \"" + file.getName() + "\" BINARY\n"
                        + "  TRACK 01 " + track + "\n"
                        + "    INDEX 01 00:00:00\n";
                try (FileOutputStream output = new FileOutputStream(cueFile)) {
                    output.write(cue.getBytes(StandardCharsets.US_ASCII));
                    output.getFD().sync();
                }
                loadFile = cueFile;
            }
            Disc disc = new Disc(loadFile, bin ? file : null, hash.toString());
            complete = true;
            return disc;
        } finally {
            if (!complete) {
                file.delete();
                if (cueFile != null) cueFile.delete();
            }
        }
    }

    private static void validateChdHeader(byte[] header) throws IOException {
        java.nio.ByteBuffer fields = java.nio.ByteBuffer.wrap(header);
        if (header.length < HEADER_BYTES || !Arrays.equals(MAGIC, Arrays.copyOf(header, MAGIC.length))
                || fields.getInt(8) != HEADER_BYTES || fields.getInt(12) != 5)
            throw new IOException("Choose a standalone CHD v5 disc");
        for (int i = 104; i < HEADER_BYTES; i++) {
            if (header[i] != 0) throw new IOException("This CHD requires a parent image");
        }
    }

    private RetroChdStaging() {}
}
