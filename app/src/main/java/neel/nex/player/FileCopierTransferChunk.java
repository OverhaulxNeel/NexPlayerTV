package neel.nex.player;

import android.app.Activity;
import android.util.Log;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import jcifs.smb.SmbFile;

/**
 * v2.4-phone: copy ONE file to another folder — every direction:
 * Internal -> SMB / OTG / Internal, SMB -> Internal / OTG / SMB,
 * OTG -> Internal / SMB / OTG. Files only, one at a time, always
 * with the destination picked by the user (BrowserActivity in pick
 * mode) and a conflict ask when the name already exists.
 *
 * What VLC itself has (cloned vlc-android source, read before
 * writing this): VLC has NO file-copy flow — its browser only
 * deletes (ConfirmDeleteDialog, then medialibrary / FileUtils),
 * and its FilePickerActivity only PICKS a path. So there is
 * nothing to port here; the engines are the ones this app already
 * owns, the same two as delete (v2.2):
 *   - local / OTG sides: plain buffered streams on the mounted
 *     filesystem paths (FileInputStream -> FileOutputStream).
 *   - SMB sides: JCIFS-ng streams — SmbFile.getInputStream() to
 *     read, SmbFile.getOutputStream() to write — with the SAME
 *     saved-login resolution as delete/APK install (passed-in
 *     login first, then the saved login in Prefs — never guest).
 * Every direction is just a stream copy between those two engines;
 * the bytes always flow through the phone (no server-side copy).
 *
 * Purely additive: nothing in the browser, player or history is
 * changed except through the callbacks below. A copy never
 * overwrites silently, never leaves a partial file behind, and
 * never touches the app's own files.
 */
/** Chunk of FileCopier — split for size only; behavior identical to the
 *  original single file. See FileCopier for the assembled class. */
abstract class FileCopierTransferChunk extends FileCopierRunChunk {
    protected static String transferFile(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress, long size, boolean overwriteAllowed) {
        // v3.4.1-phone: tell the foreground service which file is
        // moving, so its notification names it (single copies and
        // every file of a batch funnel through here).
        TvTransferState.setCurrentFile(src != null ? src.name : null);
        String r = transferBytes(activity, src, srcCreds, destFileUri, destIsSmb, destCreds,
                smb, cancelled, sharedCopied, totalBytes, progress, size,
                overwriteAllowed);
        // v3.4: tell Android's media catalogue about a video that
        // landed on this device, so All Videos (which reads that
        // catalogue) shows it straight away.
        if (r == null && !destIsSmb && !cancelled.get()) {
            VideoIndex.registerNewFile(activity, destFileUri);
        }
        return r;
    }

    /** D2/D11 temp-rename transfer. Bytes land in a uniquely
     *  named sibling temp file (CREATE_NEW reservation; local
     *  NOFOLLOW_LINKS open on API 26+), never in the destination:
     *  the destination is not truncated before setup, during the
     *  copy, or on failure/cancel — a pre-existing overwrite
     *  target survives any failed copy byte-for-byte. Only after
     *  the temp length matches the expected size AND the source
     *  size/mtime are re-checked unchanged is the temp renamed
     *  over the destination (no-replace unless the user authorised
     *  overwrite, so a destination created after the conflict
     *  check — the keep-both race — is never clobbered). */
    protected static String transferBytes(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress, long size, boolean overwriteAllowed) {
        // TV: signing mode captured ONCE per transfer; parallel
        // setup and any sequential fallback share the decision.
        final String signingMode = copySigningMode(activity);
        Log.i("NexPlayer", "copy signing mode=" + signingMode
                + " browseSigning=" + SmbSigning.jcifsSigned(signingMode)
                + " copySigning=" + SmbSigning.copySigned(signingMode));
        long[] before = statSource(src, srcCreds, smb); // {size, mtime}, -1/0 unknown
        long expected = before[0] >= 0 ? before[0] : size;
        String tempUri = null;
        try {
            tempUri = createTempSibling(destFileUri, destIsSmb, destCreds, smb);
        } catch (Exception e) {
            return FileCopierBatchStartChunk.classifyError(e, false);
        }
        long copiedBefore = sharedCopied.get();
        String r;
        if (expected >= PARALLEL_MIN_SIZE && (src.isSmb || destIsSmb)) {
            r = tryParallelTransfer(activity, src, srcCreds, tempUri, destIsSmb,
                    destCreds, smb, cancelled, sharedCopied, totalBytes, progress,
                    expected, signingMode);
            if (PARALLEL_FALLBACK.equals(r)) {
                // Setup failed before any byte was written — fall
                // through to the sequential copy into the same temp
                // (it truncates the temp only), which fails honestly
                // if the problem is real.
                r = sequentialTransfer(activity, src, srcCreds, tempUri, destIsSmb,
                        destCreds, smb, cancelled, sharedCopied, totalBytes, progress,
                        signingMode);
            }
        } else {
            r = sequentialTransfer(activity, src, srcCreds, tempUri, destIsSmb,
                    destCreds, smb, cancelled, sharedCopied, totalBytes, progress,
                        signingMode);
        }
        if (FileCopier.isCancelled(cancelled)) {
            deleteTempQuietly(tempUri, destIsSmb, destCreds, smb);
            return null; // cancel convention: caller checks the flag
        }
        if (r != null) {
            deleteTempQuietly(tempUri, destIsSmb, destCreds, smb);
            return r;
        }
        // Verify before the destination is touched at all.
        long copied = sharedCopied.get() - copiedBefore;
        String verifyFail = verifyTransfer(src, srcCreds, smb, before, expected,
                copied, tempUri, destIsSmb, destCreds);
        if (verifyFail != null) {
            deleteTempQuietly(tempUri, destIsSmb, destCreds, smb);
            return verifyFail;
        }
        if (FileCopier.isCancelled(cancelled)) {
            deleteTempQuietly(tempUri, destIsSmb, destCreds, smb);
            return null;
        }
        try {
            renameTempToDest(tempUri, destFileUri, destIsSmb, destCreds, smb,
                    overwriteAllowed);
        } catch (Exception e) {
            // Rollback-failed overwrite keeps both files:
            // deleting the temp would destroy the new copy.
            if (e.getMessage() == null
                    || !e.getMessage().contains("kept as"))
                deleteTempQuietly(tempUri, destIsSmb, destCreds, smb);
            return FileCopierBatchStartChunk.classifyError(e, false);
        }
        return null;
    }

    /** {size, mtimeMillis} of the source right now; {-1, 0} when
     *  it cannot be statted (the copy itself then fails honestly,
     *  or length verification falls back to bytes copied). */
    protected static long[] statSource(MediaItem src, Creds srcCreds, SmbClient smb) {
        try {
            if (src.isSmb) {
                SmbFile f = smb.openFile(src.uri, srcCreds.user, srcCreds.pass);
                long mt = 0;
                try { mt = f.getLastModified(); } catch (Exception ignored) {}
                return new long[]{f.length(), mt};
            }
            File f = new File(src.uri);
            if (!f.isFile()) return new long[]{-1, 0};
            return new long[]{f.length(), f.lastModified()};
        } catch (Exception e) {
            return new long[]{-1, 0};
        }
    }

    protected static long statLength(String uri, boolean isSmb,
                                     Creds creds, SmbClient smb) {
        try {
            if (isSmb) return smb.openFile(uri, creds.user, creds.pass).length();
            File f = new File(uri);
            return f.isFile() ? f.length() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** D2: final verification. Temp length must equal the expected
     *  size (or bytes copied when the size was unknowable), bytes
     *  copied must equal the expected size, and the source must
     *  not have changed size/mtime during the copy. Null = good. */
    protected static String verifyTransfer(MediaItem src, Creds srcCreds,
            SmbClient smb, long[] before, long expected, long copied,
            String tempUri, boolean destIsSmb, Creds destCreds) {
        long want = expected >= 0 ? expected : copied;
        if (expected >= 0 && copied != expected) {
            return "The copy did not finish cleanly ("
                    + copied + " of " + expected
                    + " bytes) — the destination was left unchanged.";
        }
        long tempLen = statLength(tempUri, destIsSmb, destCreds, smb);
        if (tempLen != want) {
            return "The copied file could not be verified ("
                    + tempLen + " of " + want
                    + " bytes) — the destination was left unchanged.";
        }
        long[] after = statSource(src, srcCreds, smb);
        if (before[0] >= 0 && after[0] >= 0 && after[0] != before[0]) {
            return "The source changed while copying, so the copy "
                    + "was discarded and the destination left unchanged.";
        }
        if (before[1] > 0 && after[1] > 0 && after[1] != before[1]) {
            return "The source changed while copying, so the copy "
                    + "was discarded and the destination left unchanged.";
        }
        return null;
    }

    /** Sibling temp URI for a destination (same folder, so the
     *  final rename never crosses filesystems/shares). Pure. */
    static String tempSiblingUri(String destFileUri, String unique) {
        String name = ".nex-copy-" + unique + ".tmp";
        int slash = destFileUri.lastIndexOf('/');
        return slash >= 0 ? destFileUri.substring(0, slash + 1) + name : name;
    }

    /** Reserve the temp file atomically (CREATE_NEW semantics:
     *  File.createNewFile locally, SmbFile.createNewFile on SMB —
     *  both fail rather than follow/truncate an existing name,
     *  including a planted symlink). Retries on name collision. */
    protected static String createTempSibling(String destFileUri, boolean destIsSmb,
            Creds destCreds, SmbClient smb) throws Exception {
        Exception last = null;
        for (int i = 0; i < 20; i++) {
            String temp = tempSiblingUri(destFileUri,
                    java.util.UUID.randomUUID().toString());
            try {
                if (destIsSmb) {
                    // JCIFS createNewFile() is void: it throws
                    // when the name already exists (FILE_CREATE),
                    // so reaching the return means we created it.
                    smb.openFile(temp, destCreds.user, destCreds.pass)
                            .createNewFile();
                    return temp;
                }
                if (new File(temp).createNewFile()) return temp;
            } catch (Exception e) {
                // Retry only a name collision; auth/permission
                // /network failures are real and must surface
                // now, not after 20 identical attempts.
                String m = String.valueOf(e.getMessage());
                if (!m.contains("COLLISION")
                        && !m.toLowerCase(java.util.Locale.ROOT)
                                .contains("already exists")) throw e;
                last = e;
            }
        }
        throw last != null ? last
                : new java.io.IOException("could not create a temporary file");
    }

    protected static void deleteTempQuietly(String tempUri, boolean destIsSmb,
            Creds destCreds, SmbClient smb) {
        if (tempUri == null) return;
        try {
            if (destIsSmb) {
                smb.openFile(tempUri, destCreds.user, destCreds.pass).delete();
            } else {
                new File(tempUri).delete();
            }
        } catch (Exception ignored) {}
    }

    /** Rename the verified temp onto the destination. Without
     *  overwrite authorisation this is no-replace: a destination
     *  that appeared after the conflict check fails the rename
     *  instead of being clobbered (D11 keep-both race). With
     *  authorisation, local is an atomic replace (API 26+);
     *  SMB / older Android swap via a backup name and roll back
     *  on failure, so the old destination is never lost to a
     *  half-finished rename. */
    protected static void renameTempToDest(String tempUri, String destFileUri,
            boolean destIsSmb, Creds destCreds, SmbClient smb,
            boolean overwriteAllowed) throws Exception {
        if (destIsSmb) {
            SmbFile tmp = smb.openFile(tempUri, destCreds.user, destCreds.pass);
            SmbFile dst = smb.openFile(destFileUri, destCreds.user, destCreds.pass);
            if (!dst.exists()) {
                tmp.renameTo(dst);
                return;
            }
            if (!overwriteAllowed) {
                throw new java.io.IOException(
                        "a file with that name already exists at the destination");
            }
            if (dst.isDirectory()) {
                throw new java.io.IOException(
                        "a folder with that name already exists at the destination");
            }
            String backupUri = tempSiblingUri(destFileUri,
                    "old-" + java.util.UUID.randomUUID().toString());
            SmbFile backup = smb.openFile(backupUri, destCreds.user, destCreds.pass);
            dst.renameTo(backup);
            try {
                tmp.renameTo(dst);
            } catch (Exception e) {
                try {
                    backup.renameTo(dst);
                } catch (Exception rollbackFailed) {
                    // Old file is the .nex-copy-old-* backup,
                    // new copy is the temp: keep BOTH, say so.
                    throw new java.io.IOException(
                            "overwrite failed; old file kept as "
                            + backupUri + ", new copy kept as "
                            + tempUri, e);
                }
                throw e;
            }
            try {
                backup.delete();
                if (backup.exists())
                    NexLog.note("NexPlayer",
                            "overwrite backup left: " + backupUri);
            } catch (Exception ignored) {}
            return;
        }
        File tmp = new File(tempUri);
        File dst = new File(destFileUri);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                if (overwriteAllowed) {
                    java.nio.file.Files.move(tmp.toPath(), dst.toPath(),
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    java.nio.file.Files.move(tmp.toPath(), dst.toPath(),
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                }
                return;
            } catch (java.io.IOException
                    | UnsupportedOperationException e) {
                // FAT/USB/FUSE quirk (EPERM etc.): destination
                // untouched, fall through to rename/backup-swap
                // below with the same replace semantics. A
                // no-replace collision also lands here and is
                // re-refused by the existence check below.
                if (!tmp.exists()) throw e;
            }
        }
        // API 24/25: no java.nio.file. rename(2) replaces an
        // existing file (and replaces a symlink itself, never its
        // target), so no-replace needs an existence check first —
        // lstat sees even a dangling symlink.
        if (!overwriteAllowed && localExistsNoFollow(dst)) {
            throw new java.io.IOException(
                    "a file with that name already exists at the destination");
        }
        if (tmp.renameTo(dst)) return;
        if (overwriteAllowed && dst.isFile()) {
            File backup = new File(tempSiblingUri(destFileUri,
                    "old-" + java.util.UUID.randomUUID().toString()));
            if (dst.renameTo(backup)) {
                if (tmp.renameTo(dst)) {
                    backup.delete();
                    return;
                }
                backup.renameTo(dst); // roll back
            }
        }
        throw new java.io.IOException("could not move the copied file into place");
    }

    protected static boolean localExistsNoFollow(File f) {
        try {
            android.system.Os.lstat(f.getAbsolutePath());
            return true;
        } catch (Exception e) {
            return f.exists();
        }
    }

    /** The original sequential copy (one request at a time), kept
     *  for small files, local-only copies, and as the fallback when
     *  the parallel setup fails. Unchanged behaviour from v2.5. */
    protected static String sequentialTransfer(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress, final String signingMode) {
        InputStream in = null;
        OutputStream out = null;
        // v3.5-phone: SMBJ connections for the sequential path
        // (closed in the finally below, after the streams).
        SmbjCopy srcSmbj = null;
        SmbjCopy dstSmbj = null;
        // JCIFS fallback data path must use the COPY signing
        // decision, not the browse-signed base context: Smart
        // sequential copies were signed (slow), and a client
        // built before an Off->On change copied unsigned.
        jcifs.CIFSContext copyCtx = null;
        java.util.concurrent.atomic.AtomicLong lastReportAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        try {
            // v3.5-phone: try the SMBJ engine first — one
            // connection per SMB side, streams over it. Any
            // failure falls back to the jcifs streams below
            // (the copy still goes, only slower).
            try {
                if (src.isSmb) srcSmbj = connectSmbjFor(src.uri, srcCreds, signingMode);
                if (destIsSmb) dstSmbj = connectSmbjFor(destFileUri, destCreds, signingMode);
                if (srcSmbj != null || dstSmbj != null) {
                    SmbjCopy probe = srcSmbj != null ? srcSmbj : dstSmbj;
                    Log.i("NexPlayer", "copy engine=smbj (sequential)"
                            + " mode=" + probe.modeLabel()
                            + " dialect=" + probe.dialect()
                            + " signing=" + probe.signingLabel()
                            + " maxWrite=" + probe.maxWriteSize());
                }
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable (mode=" + signingMode
                        + "), falling back to jcifs copySigning="
                        + SmbSigning.copySigned(signingMode) + ": " + e);
                closeSmbjCopies(new SmbjCopy[]{srcSmbj});
                closeSmbjCopies(new SmbjCopy[]{dstSmbj});
                srcSmbj = null;
                dstSmbj = null;
            }
            if ((src.isSmb || destIsSmb) && srcSmbj == null && dstSmbj == null) {
                copyCtx = smb.newWorkerContext(signingMode);
                if (copyCtx == null && (SmbSigning.copySigned(signingMode)
                        || !smb.jcifsStarted()
                        || smb.baseSigning() != SmbSigning.copySigned(signingMode))) {
                    // Sign On must not silently copy unsigned on
                    // the shared base context.
                    throw new java.io.IOException(
                            "signed JCIFS copy context unavailable");
                }
            }
            if (src.isSmb) {
                in = srcSmbj != null
                        ? srcSmbj.openInputStream(
                                SmbjCopy.split(SmbClient.stripCredentials(
                                        SmbClient.decodeSmbPath(src.uri)))[2])
                        : smb.openFileInContext(src.uri, srcCreds.user,
                                srcCreds.pass, copyCtx).getInputStream();
            } else {
                in = new FileInputStream(new File(src.uri));
            }
            if (destIsSmb) {
                out = dstSmbj != null
                        ? dstSmbj.openOutputStream(
                                SmbjCopy.split(SmbClient.stripCredentials(
                                        SmbClient.decodeSmbPath(destFileUri)))[2])
                        : smb.openFileInContext(destFileUri, destCreds.user,
                                destCreds.pass, copyCtx).getOutputStream();
            } else if (android.os.Build.VERSION.SDK_INT >= 26) {
                // D11: the temp was reserved CREATE_NEW; open it
                // NOFOLLOW_LINKS so a swapped-in symlink is refused
                // instead of written through.
                try {
                    out = java.nio.file.Files.newOutputStream(
                            new File(destFileUri).toPath(),
                            java.nio.file.StandardOpenOption.WRITE,
                            java.nio.file.StandardOpenOption
                                    .TRUNCATE_EXISTING,
                            java.nio.file.LinkOption.NOFOLLOW_LINKS);
                } catch (java.io.IOException
                        | UnsupportedOperationException e) {
                    // FAT/FUSE may not support NOFOLLOW: temp
                    // is a fresh UUID name; refuse a symlink,
                    // else plain stream.
                    if (FileOps.isSymlink(new File(destFileUri)))
                        throw e;
                    out = new FileOutputStream(
                            new File(destFileUri));
                }
            } else {
                out = new FileOutputStream(new File(destFileUri));
            }
            byte[] buf = new byte[COPY_BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (FileCopier.isCancelled(cancelled)) return null;
                out.write(buf, 0, n);
                sharedCopied.addAndGet(n);
                reportProgress(activity, progress, sharedCopied, totalBytes, lastReportAt);
            }
            out.flush();
            return null;
        } catch (Exception e) {
            return FileCopierBatchStartChunk.classifyError(e, false);
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            closeSmbjCopies(new SmbjCopy[]{srcSmbj});
            closeSmbjCopies(new SmbjCopy[]{dstSmbj});
            SmbClient.closeWorkerContext(copyCtx);
        }
    }

    /** The parallel engine. Returns null on success OR on cancel,
     *  PARALLEL_FALLBACK when setup failed before any byte was
     *  written, or the real reason on failure. */
    protected static String tryParallelTransfer(final Activity activity, final MediaItem src,
            final Creds srcCreds, final String destFileUri, final boolean destIsSmb,
            final Creds destCreds, final SmbClient smb,
            final java.util.concurrent.atomic.AtomicBoolean cancelled,
            final java.util.concurrent.atomic.AtomicLong sharedCopied, final long totalBytes,
            final CopySheet progress, final long size,
            final String signingMode) {
        // The source must still exist RIGHT NOW: SmbRandomAccessFile
        // opens "r" with O_CREAT, which would create an empty file
        // at the source path if it had just been deleted. A missing
        // source falls back to the sequential copy, which fails
        // honestly with "file not found".
        try {
            boolean srcExists = src.isSmb
                    ? smb.openFile(src.uri, srcCreds.user, srcCreds.pass).exists()
                    : new File(src.uri).exists();
            if (!srcExists) return PARALLEL_FALLBACK;
        } catch (Exception e) {
            return PARALLEL_FALLBACK;
        }
        // D2: NO truncate-first. destFileUri here is the reserved
        // sibling temp (transferBytes created it CREATE_NEW); the
        // real destination is untouched until the verified temp
        // is renamed over it. Setup failure below falls back to
        // sequential into the same temp.
        // v3.5.1-phone — probe the SMBJ engine FIRST (one
        // connection per SMB side), because the worker count and
        // chunk size now depend on the engine AND the direction:
        // an SMBJ upload runs 4 workers x 2 MB (see the
        // PARALLEL_UPLOAD_*_SMBJ constants); everything else runs
        // 16 x 512 KB. The probe connections are closed again —
        // the per-worker ones are built below once workers is
        // known. If ANY probe fails, the whole transfer runs on
        // the jcifs engine exactly as before.
        boolean useSmbj = src.isSmb || destIsSmb;
        if (useSmbj) {
            SmbjCopy srcProbe = null;
            SmbjCopy dstProbe = null;
            try {
                if (src.isSmb) srcProbe = connectSmbjFor(src.uri, srcCreds, signingMode);
                if (destIsSmb) dstProbe = connectSmbjFor(destFileUri, destCreds, signingMode);
                SmbjCopy probe = srcProbe != null ? srcProbe : dstProbe;
                Log.i("NexPlayer", "copy engine=smbj"
                        + " mode=" + probe.modeLabel()
                        + " dialect=" + probe.dialect()
                        + " signing=" + probe.signingLabel()
                        + " maxWrite=" + probe.maxWriteSize());
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable (mode=" + signingMode
                        + "), falling back to jcifs copySigning="
                        + SmbSigning.copySigned(signingMode) + ": " + e);
                useSmbj = false;
            } finally {
                closeSmbjCopies(new SmbjCopy[]{srcProbe});
                closeSmbjCopies(new SmbjCopy[]{dstProbe});
            }
        }
        final boolean uploadSmbj = useSmbj && destIsSmb;
        final int chunkSize = uploadSmbj
                ? PARALLEL_UPLOAD_CHUNK_SIZE_SMBJ : PARALLEL_CHUNK_SIZE;
        // D12: absurd server-reported sizes must not overflow the
        // chunk count; sequential streaming handles them honestly.
        if (size < 0 || size / chunkSize > 100_000_000L) {
            return PARALLEL_FALLBACK;
        }
        final int totalChunks = (int) ((size + chunkSize - 1) / chunkSize);
        final int workers = Math.min(uploadSmbj
                ? PARALLEL_UPLOAD_WORKERS_SMBJ : PARALLEL_WORKERS, totalChunks);
        final ChunkIO[] srcIOs = new ChunkIO[workers];
        final ChunkIO[] dstIOs = new ChunkIO[workers];
        // v3.5-phone — SMBJ connections, one per worker per SMB
        // side (the same per-worker model as the JCIFS contexts
        // below). A per-worker connect failure after the probe
        // passed falls the whole transfer back to sequential
        // (the existing catch below) rather than mixing engines
        // mid-copy. All SMBJ connections are closed in the
        // finally below — they hold open TCP connections and
        // sessions, and must never leak one per large file.
        final SmbjCopy[] srcSmbj = new SmbjCopy[workers];
        final SmbjCopy[] dstSmbj = new SmbjCopy[workers];
        // v2.5.7 — one JCIFS context per worker (the speed fix):
        // every worker on the shared context funnels through ONE
        // TCP connection and ONE SMB2 credit pool (the pool hands
        // every caller on one context the same transport), so 8
        // workers could never put more than the server's granted
        // credits in flight — ~1 credit x 64 KB / RTT = ~10 MB/s
        // sustained, exactly what Neel measured. A context per
        // worker is a connection + credit pool per worker, so the 8
        // workers genuinely run in parallel. A worker whose context
        // fails to build falls back to the shared context (that
        // worker is slow, the copy still goes); only a failed
        // ChunkIO open falls the whole transfer back to sequential,
        // exactly as before. All worker contexts are closed in the
        // finally below — they hold open TCP connections and
        // sessions, and must never leak one per large file.
        // v3.5: skipped entirely when SMBJ is in use — the SMBJ
        // connections above are the per-worker connections then.
        final jcifs.CIFSContext[] workerCtxs = new jcifs.CIFSContext[workers];
        try {
            if (useSmbj) {
                for (int i = 0; i < workers; i++) {
                    if (src.isSmb) srcSmbj[i] = connectSmbjFor(src.uri, srcCreds, signingMode);
                    if (destIsSmb) dstSmbj[i] = connectSmbjFor(destFileUri, destCreds, signingMode);
                }
            }
            for (int i = 0; i < workers; i++) {
                if ((src.isSmb || destIsSmb) && !useSmbj) {
                    try { workerCtxs[i] = smb.newWorkerContext(signingMode); }
                    catch (Exception ignored) {}
                    if (workerCtxs[i] == null
                            && (SmbSigning.copySigned(signingMode)
                                || !smb.jcifsStarted()
                                || smb.baseSigning()
                                    != SmbSigning.copySigned(signingMode))) {
                        // Shared-context fallback would copy under
                        // the browse decision (Smart: signed;
                        // stale Off client in Sign On: unsigned).
                        // Sequential retries one copy context.
                        throw new java.io.IOException(
                                "JCIFS copy worker context unavailable");
                    }
                }
                srcIOs[i] = (useSmbj && src.isSmb)
                        ? openSmbjChunkIO(src.uri, srcSmbj[i], false)
                        : openChunkIO(src.uri, src.isSmb, srcCreds, smb, false, workerCtxs[i]);
                dstIOs[i] = (useSmbj && destIsSmb)
                        ? openSmbjChunkIO(destFileUri, dstSmbj[i], true)
                        : openChunkIO(destFileUri, destIsSmb, destCreds, smb, true, workerCtxs[i]);
            }
        } catch (Exception e) {
            closeChunkIOs(srcIOs);
            closeChunkIOs(dstIOs);
            closeWorkerContexts(workerCtxs);
            closeSmbjCopies(srcSmbj);
            closeSmbjCopies(dstSmbj);
            return PARALLEL_FALLBACK;
        }
        final java.util.concurrent.atomic.AtomicInteger nextChunk =
                new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicReference<String> failure =
                new java.util.concurrent.atomic.AtomicReference<String>(null);
        final java.util.concurrent.atomic.AtomicLong lastReportAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(workers,
                        new java.util.concurrent.ThreadFactory() {
                    protected final java.util.concurrent.atomic.AtomicInteger n =
                            new java.util.concurrent.atomic.AtomicInteger(0);
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "nex-copy-" + n.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    }
                });
        for (int i = 0; i < workers; i++) {
            final ChunkIO srcIO = srcIOs[i];
            final ChunkIO dstIO = dstIOs[i];
            pool.execute(new Runnable() {
                @Override public void run() {
                    byte[] buf = new byte[chunkSize];
                    while (true) {
                        if (FileCopier.isCancelled(cancelled) || failure.get() != null) return;
                        int c = nextChunk.getAndIncrement();
                        if (c >= totalChunks) return;
                        long start = (long) c * chunkSize;
                        long len = Math.min(chunkSize, size - start);
                        try {
                            srcIO.seek(start);
                            long got = 0;
                            while (got < len) {
                                if (FileCopier.isCancelled(cancelled) || failure.get() != null) return;
                                int r = srcIO.read(buf, (int) got, (int) (len - got));
                                if (r <= 0) {
                                    throw new java.io.IOException(
                                            "Unexpected end of file while reading");
                                }
                                got += r;
                            }
                            dstIO.seek(start);
                            dstIO.write(buf, 0, (int) len);
                            sharedCopied.addAndGet(len);
                            reportProgress(activity, progress, sharedCopied,
                                    totalBytes, lastReportAt);
                        } catch (Exception e) {
                            failure.compareAndSet(null, FileCopierBatchStartChunk.classifyError(e, false));
                            return;
                        }
                    }
                }
            });
        }
        pool.shutdown();
        try {
            // D12 bounded wait with escalation. The old unbounded
            // await assumed JCIFS 3 s timeouts bound every stuck
            // request, but this path also runs SMBJ and local
            // random-access I/O, where a blocked read/write ignores
            // the cancel flag — a hostile/slow server could pin the
            // transfer thread, foreground service, locks and the
            // in-flight registration despite Cancel. Now: poll in
            // 1 s slices; once cancelled/failed, give workers a
            // short grace, then CLOSE their streams/connections to
            // unblock the I/O, interrupt, and wait one final bounded
            // grace. Workers are daemon threads, so even a worker
            // that still will not die cannot pin the transfer.
            long escalateAt = 0;
            boolean escalated = false;
            while (!pool.awaitTermination(1,
                    java.util.concurrent.TimeUnit.SECONDS)) {
                boolean stopping = FileCopier.isCancelled(cancelled)
                        || failure.get() != null;
                if (!stopping) continue;
                long now = System.currentTimeMillis();
                if (escalateAt == 0) escalateAt = now + 5000;
                if (!escalated && now >= escalateAt) {
                    escalated = true;
                    closeChunkIOs(srcIOs);
                    closeChunkIOs(dstIOs);
                    closeSmbjCopies(srcSmbj);
                    closeSmbjCopies(dstSmbj);
                    closeWorkerContexts(workerCtxs);
                    pool.shutdownNow();
                    escalateAt = now + 10000;
                } else if (escalated && now >= escalateAt) {
                    failure.compareAndSet(null,
                            "The copy did not stop cleanly and was abandoned.");
                    break;
                }
            }
        } catch (InterruptedException e) {
            cancelled.set(true);
            pool.shutdownNow();
        } finally {
            closeChunkIOs(srcIOs);
            closeChunkIOs(dstIOs);
            closeWorkerContexts(workerCtxs);
            closeSmbjCopies(srcSmbj);
            closeSmbjCopies(dstSmbj);
        }
        if (FileCopier.isCancelled(cancelled)) return null;
        return failure.get();
    }

    /** v2.5.7: release the per-worker contexts from
     *  tryParallelTransfer (closes each one's transport pool —
     *  its TCP connection and session). Best effort, never throws.
     *  Null entries (a worker that fell back to the shared
     *  context) are skipped — the shared context is never closed
     *  here, it belongs to the SmbClient. */
    protected static void closeWorkerContexts(jcifs.CIFSContext[] ctxs) {
        if (ctxs == null) return;
        for (int i = 0; i < ctxs.length; i++) {
            if (ctxs[i] != null) {
                SmbClient.closeWorkerContext(ctxs[i]);
                ctxs[i] = null;
            }
        }
    }

    /** First free "name (n).ext" in the destination folder — the
     *  "Keep both" name. Runs on a background thread (it does I/O).
     *  Falls back to "name (1).ext" when the check itself fails. */
    protected static String firstFreeName(Activity activity, SmbClient smb,
                                        String destFolderUri, boolean destIsSmb,
                                        Creds destCreds, String name) {
        // v3.4: the extension is looked for in the LAST path segment
        // only — a rel path like "Season.1/ep" has no extension.
        int dot = name.lastIndexOf('.');
        if (dot <= name.lastIndexOf('/') + 1) dot = -1;
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 1; n < 1000; n++) {
            String candidate = base + " (" + n + ")" + ext;
            try {
                boolean exists;
                if (destIsSmb) {
                    exists = smb.openFile(FileCopierBatchStartChunk.joinName(destFolderUri, candidate),
                            destCreds.user, destCreds.pass).exists();
                } else {
                    exists = new File(FileCopierBatchStartChunk.joinName(destFolderUri, candidate)).exists();
                }
                if (!exists) return candidate;
            } catch (Exception e) {
                return base + " (1)" + ext;
            }
        }
        return base + " (1)" + ext;
    }

    /** v3.4: true when a local path resolves (symlinks and ".."
     *  included) to somewhere inside the given folder. */
}
