package com.scanpro.smartyt.player;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.upstream.TransferListener;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ChunkedYoutubeDataSource implements DataSource {
    private static final String TAG = "ChunkedYT";
    private static final long CHUNK_SIZE = 1024L * 1024L;

    public static class Factory implements DataSource.Factory {
        private final HttpDataSource.Factory upstreamFactory;

        public Factory(HttpDataSource.Factory upstreamFactory) {
            this.upstreamFactory = upstreamFactory;
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new ChunkedYoutubeDataSource(upstreamFactory.createDataSource());
        }
    }

    private final DataSource upstream;
    private DataSpec baseSpec;
    private boolean chunkedMode = false;
    private boolean singlePassNoChunk = false;
    private boolean chunkOpen = false;
    private boolean preferHeaderRange = false;
    private long totalLength = C.LENGTH_UNSET;
    private long nextPosition = 0L;
    private long remaining = C.LENGTH_UNSET;
    private long chunkBytesRead = 0L;

    public ChunkedYoutubeDataSource(DataSource upstream) {
        this.upstream = upstream;
    }

    @Override
    public void addTransferListener(@NonNull TransferListener transferListener) {
        upstream.addTransferListener(transferListener);
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        baseSpec = dataSpec;
        chunkedMode = shouldChunk(dataSpec.uri);
        singlePassNoChunk = false;
        chunkOpen = false;
        preferHeaderRange = false;
        chunkBytesRead = 0L;

        if (!chunkedMode) {
            return upstream.open(dataSpec);
        }

        totalLength = parseClen(dataSpec.uri);
        nextPosition = dataSpec.position;
        if (dataSpec.length != C.LENGTH_UNSET) {
            remaining = dataSpec.length;
        } else if (totalLength != C.LENGTH_UNSET) {
            remaining = Math.max(0L, totalLength - nextPosition);
        } else {
            remaining = C.LENGTH_UNSET;
        }

        if (remaining == 0L) {
            return 0L;
        }

        openNextChunk();
        if (remaining == C.LENGTH_UNSET && totalLength != C.LENGTH_UNSET) {
            remaining = Math.max(0L, totalLength - dataSpec.position);
        }
        return remaining;
    }

    private DataSpec buildQueryRangeSpec(long start, long end) {
        String baseUriStr = baseSpec.uri.toString();
        String sep = baseUriStr.contains("?") ? "&" : "?";
        String rangedStr;
        if (baseUriStr.contains("range=")) {
            rangedStr = baseUriStr.replaceAll("([?&])range=[^&]*", "$1range=" + start + "-" + end);
        } else {
            rangedStr = baseUriStr + sep + "range=" + start + "-" + end;
        }
        return baseSpec.buildUpon()
                .setUri(Uri.parse(rangedStr))
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET)
                .build();
    }

    private DataSpec buildHeaderRangeSpec(long start, long length) {
        Uri cleanUri = baseSpec.uri;
        String baseUriStr = cleanUri.toString();
        if (baseUriStr.contains("range=")) {
            String stripped = baseUriStr
                    .replaceAll("([?&])range=[^&]*&?", "$1")
                    .replaceAll("[?&]$", "");
            cleanUri = Uri.parse(stripped);
        }
        return baseSpec.buildUpon()
                .setUri(cleanUri)
                .setPosition(start)
                .setLength(length)
                .build();
    }

    private boolean openNextChunk() throws IOException {
        closeChunkQuietly();
        if (remaining == 0L) return false;
        if (totalLength != C.LENGTH_UNSET && nextPosition >= totalLength) return false;

        long toRequest = (remaining != C.LENGTH_UNSET) ? Math.min(CHUNK_SIZE, remaining) : CHUNK_SIZE;
        if (totalLength != C.LENGTH_UNSET) {
            long leftInFile = totalLength - nextPosition;
            if (leftInFile <= 0L) return false;
            toRequest = Math.min(toRequest, leftInFile);
        }
        if (toRequest <= 0L) return false;

        long endPos = nextPosition + toRequest - 1L;
        long t0 = SystemClock.elapsedRealtime();
        String host = baseSpec.uri.getHost() != null ? baseSpec.uri.getHost() : "?";
        String itag = safeParam(baseSpec.uri, "itag");
        String client = safeParam(baseSpec.uri, "c");

        long opened;
        try {
            DataSpec firstSpec = preferHeaderRange
                    ? buildHeaderRangeSpec(nextPosition, toRequest)
                    : buildQueryRangeSpec(nextPosition, endPos);
            opened = upstream.open(firstSpec);
        } catch (HttpDataSource.InvalidResponseCodeException firstErr) {
            long dt = SystemClock.elapsedRealtime() - t0;
            Log.w(TAG, "Chunk FAIL mode=" + (preferHeaderRange ? "HDR" : "QRY")
                    + " code=" + firstErr.responseCode
                    + " range=" + nextPosition + "-" + endPos
                    + " itag=" + itag + " c=" + client + " host=" + host + " ms=" + dt);
            closeChunkQuietly();

            if (firstErr.responseCode == 403 || firstErr.responseCode == 400 || firstErr.responseCode == 416) {
                boolean altHeader = !preferHeaderRange;
                long t1 = SystemClock.elapsedRealtime();
                try {
                    DataSpec altSpec = altHeader
                            ? buildHeaderRangeSpec(nextPosition, toRequest)
                            : buildQueryRangeSpec(nextPosition, endPos);
                    opened = upstream.open(altSpec);
                    preferHeaderRange = altHeader;
                    Log.i(TAG, "Chunk ALT OK mode=" + (altHeader ? "HDR" : "QRY")
                            + " range=" + nextPosition + "-" + endPos
                            + " itag=" + itag + " ms=" + (SystemClock.elapsedRealtime() - t1));
                } catch (HttpDataSource.InvalidResponseCodeException secondErr) {
                    Log.e(TAG, "Chunk ALT FAIL mode=" + (altHeader ? "HDR" : "QRY")
                            + " code=" + secondErr.responseCode
                            + " range=" + nextPosition + "-" + endPos
                            + " itag=" + itag + " c=" + client + " host=" + host
                            + " ms=" + (SystemClock.elapsedRealtime() - t1));
                    throw secondErr;
                }
            } else {
                throw firstErr;
            }
        }

        chunkOpen = true;
        if (nextPosition == CHUNK_SIZE) {
            Log.i(TAG, "Chunk OK >1MB mode=" + (preferHeaderRange ? "HDR" : "QRY") + " itag=" + itag + " c=" + client + " ms=" + (SystemClock.elapsedRealtime() - t0));
        }
        chunkBytesRead = 0L;

        long contentRangeTotal = parseTotalFromHeaders(upstream.getResponseHeaders());
        if (contentRangeTotal > 0L) {
            totalLength = contentRangeTotal;
            if (baseSpec.length == C.LENGTH_UNSET) {
                remaining = Math.max(0L, totalLength - nextPosition);
            }
        } else if (opened != C.LENGTH_UNSET && opened > toRequest) {
            singlePassNoChunk = true;
            remaining = opened;
        } else if (opened != C.LENGTH_UNSET && opened >= 0L && opened < toRequest) {
            totalLength = nextPosition + opened;
            remaining = opened;
        }
        return true;
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int readLength) throws IOException {
        if (!chunkedMode) {
            return upstream.read(buffer, offset, readLength);
        }
        if (readLength == 0) return 0;

        while (true) {
            if (remaining == 0L) {
                return C.RESULT_END_OF_INPUT;
            }
            if (!chunkOpen) {
                if (singlePassNoChunk || !openNextChunk()) {
                    return C.RESULT_END_OF_INPUT;
                }
            }

            int read = upstream.read(buffer, offset, readLength);
            if (read == C.RESULT_END_OF_INPUT) {
                closeChunkQuietly();
                if (singlePassNoChunk || remaining == 0L || chunkBytesRead == 0L) {
                    return C.RESULT_END_OF_INPUT;
                }
                if (totalLength != C.LENGTH_UNSET && nextPosition >= totalLength) {
                    return C.RESULT_END_OF_INPUT;
                }
                continue;
            }
            if (read > 0) {
                chunkBytesRead += read;
                nextPosition += read;
                if (remaining != C.LENGTH_UNSET) {
                    remaining = Math.max(0L, remaining - read);
                }
            }
            return read;
        }
    }

    @Nullable
    @Override
    public Uri getUri() {
        Uri u = upstream.getUri();
        return u != null ? u : (baseSpec != null ? baseSpec.uri : null);
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        Map<String, List<String>> h = upstream.getResponseHeaders();
        return h != null ? h : Collections.emptyMap();
    }

    @Override
    public void close() throws IOException {
        baseSpec = null;
        chunkedMode = false;
        singlePassNoChunk = false;
        preferHeaderRange = false;
        totalLength = C.LENGTH_UNSET;
        remaining = C.LENGTH_UNSET;
        nextPosition = 0L;
        chunkBytesRead = 0L;
        if (chunkOpen) {
            chunkOpen = false;
            upstream.close();
        } else {
            try {
                upstream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void closeChunkQuietly() {
        if (chunkOpen) {
            chunkOpen = false;
            try {
                upstream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean shouldChunk(@Nullable Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        String path = uri.getPath();
        if (host == null || path == null) return false;
        String lh = host.toLowerCase(Locale.US);
        String lp = path.toLowerCase(Locale.US);
        if (!lh.contains("googlevideo.com") || !lp.contains("videoplayback")) {
            return false;
        }
        String full = uri.toString().toLowerCase(Locale.US);
        return !(full.contains(".m3u8") || full.contains(".mpd") || full.contains("/playlist/"));
    }

    private static String safeParam(Uri uri, String key) {
        try {
            String v = uri.getQueryParameter(key);
            return v != null ? v : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private static long parseClen(@Nullable Uri uri) {
        if (uri == null) return C.LENGTH_UNSET;
        try {
            String clen = uri.getQueryParameter("clen");
            if (clen != null && !clen.isEmpty()) {
                long v = Long.parseLong(clen.trim());
                if (v > 0L) return v;
            }
        } catch (Exception ignored) {
        }
        return C.LENGTH_UNSET;
    }

    private static long parseTotalFromHeaders(@Nullable Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) return C.LENGTH_UNSET;
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.equalsIgnoreCase("content-range")) {
                List<String> vals = entry.getValue();
                if (vals != null && !vals.isEmpty()) {
                    String v = vals.get(0);
                    if (v != null) {
                        int slash = v.lastIndexOf('/');
                        if (slash >= 0 && slash + 1 < v.length()) {
                            String totalStr = v.substring(slash + 1).trim();
                            if (!"*".equals(totalStr)) {
                                try {
                                    long total = Long.parseLong(totalStr);
                                    if (total > 0L) return total;
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                }
            }
        }
        return C.LENGTH_UNSET;
    }
}