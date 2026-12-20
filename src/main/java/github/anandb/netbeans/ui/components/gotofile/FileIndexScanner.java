package github.anandb.netbeans.ui.components.gotofile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.FileCacheQuery;
import github.anandb.netbeans.pattern.FileNameMatcher;

/**
 * Runs the {@link FileNameMatcher} scan behind {@code GoToFileDialog} off the EDT.
 *
 * <p>A newer query supersedes an older one. The generation is checked while
 * scanning, again before publishing, and once more on the EDT, so a slow scan
 * can neither burn the whole index after the user typed on nor overwrite a
 * newer result list.</p>
 *
 * <p>Layer: ui feature helper — no Swing state, only {@link SwingUtilities} to
 * hand the finished list to the EDT.</p>
 */
final class FileIndexScanner {

    /** Checked every this many files so a superseded scan aborts promptly. */
    private static final int CANCEL_CHECK_MASK = 63;

    /** One finished scan. {@code hits} is empty when the query was unusable. */
    record ScanResult(long generation, String query, List<FileCacheQuery.CachedFile> hits,
            int indexedCount, boolean usable, long elapsedNanos) {
    }

    /** Pool for the scans; scans are short, so one worker keeps ordering simple. */
    private static final RequestProcessor POOL = new RequestProcessor("GoToFileSearch", 1);

    private final Executor executor;
    private final Consumer<ScanResult> publisher;
    private final AtomicLong generation = new AtomicLong();

    /**
     * @param executor runs the scan
     * @param publisher receives each surviving result on the EDT
     */
    FileIndexScanner(Executor executor, Consumer<ScanResult> publisher) {
        this.executor = executor;
        this.publisher = publisher;
    }

    /** Shared single-threaded scanner used by the dialog. */
    static FileIndexScanner withDefaultExecutor(Consumer<ScanResult> publisher) {
        return new FileIndexScanner(POOL, publisher);
    }

    /**
     * Starts a scan of {@code files} for {@code query}. A scan still running for
     * an older query is superseded and publishes nothing.
     */
    void search(String query, List<FileCacheQuery.CachedFile> files, int limit) {
        long gen = generation.incrementAndGet();
        executor.execute(() -> {
            ScanResult result = scan(gen, query.trim(), files, limit,
                    () -> gen != generation.get());
            if (result == null || gen != generation.get()) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                if (gen != generation.get()) {
                    return;
                }
                publisher.accept(result);
            });
        });
    }

    /**
     * Scans {@code files} on the calling thread, returning at most {@code limit}
     * matches. Plain queries are ranked by score; globs keep the previous
     * index-order scan. Returns {@code null} when {@code cancelled} turned true.
     */
    static ScanResult scan(long gen, String queryText, List<FileCacheQuery.CachedFile> files,
            int limit, BooleanSupplier cancelled) {
        long startedAt = System.nanoTime();
        FileNameMatcher.Query query = FileNameMatcher.compile(queryText);
        int indexed = files.size();
        if (!query.usable()) {
            return new ScanResult(gen, queryText, List.of(), indexed, false,
                    System.nanoTime() - startedAt);
        }
        List<FileCacheQuery.CachedFile> hits = query.isGlob()
                ? scanGlob(query, files, limit, cancelled)
                : scanRanked(query, files, limit, cancelled);
        if (hits == null) {
            return null;
        }
        return new ScanResult(gen, queryText, hits, indexed, true,
                System.nanoTime() - startedAt);
    }

    /** Previous glob behavior: first matches in index order, capped at {@code limit}. */
    private static List<FileCacheQuery.CachedFile> scanGlob(FileNameMatcher.Query query,
            List<FileCacheQuery.CachedFile> files, int limit, BooleanSupplier cancelled) {
        List<FileCacheQuery.CachedFile> hits = new ArrayList<>();
        int inspected = 0;
        for (FileCacheQuery.CachedFile cf : files) {
            if (hits.size() >= limit) {
                break;
            }
            if ((inspected++ & CANCEL_CHECK_MASK) == 0 && cancelled.getAsBoolean()) {
                return null;
            }
            String name = cf.fileObject().getNameExt();
            if (query.score(name, cf.relativePath(),
                    cf.lowerFileNameOr(name), cf.lowerRelativePath()) != FileNameMatcher.NO_MATCH) {
                hits.add(cf);
            }
        }
        return hits;
    }

    /** Plain query: score all candidates and keep the best {@code limit} in primitive heaps. */
    private static List<FileCacheQuery.CachedFile> scanRanked(FileNameMatcher.Query query,
            List<FileCacheQuery.CachedFile> files, int limit, BooleanSupplier cancelled) {
        if (limit <= 0) {
            return List.of();
        }
        int[] heapScore = new int[Math.min(limit, 64)];
        int[] heapIndex = new int[heapScore.length];
        byte[] heapName = new byte[heapScore.length];
        int heapSize = 0;
        int filenameHits = 0;
        int inspected = 0;
        int index = 0;
        for (FileCacheQuery.CachedFile cf : files) {
            if ((inspected++ & CANCEL_CHECK_MASK) == 0 && cancelled.getAsBoolean()) {
                return null;
            }
            String name = cf.fileObject().getNameExt();
            int score = query.scoreName(name, cf.lowerFileNameOr(name));
            boolean fromName = score != FileNameMatcher.NO_MATCH;
            if (!fromName && !(heapSize == limit && filenameHits == limit)) {
                // Once the heap is all filename hits, no path-only hit can enter it.
                score = query.scorePath(cf.relativePath(), cf.lowerRelativePath());
            }
            if (score != FileNameMatcher.NO_MATCH) {
                if (heapSize < limit) {
                    if (heapSize == heapScore.length) {
                        int grown = Math.min(limit, heapScore.length * 2);
                        heapScore = Arrays.copyOf(heapScore, grown);
                        heapIndex = Arrays.copyOf(heapIndex, grown);
                        heapName = Arrays.copyOf(heapName, grown);
                    }
                    heapScore[heapSize] = score;
                    heapIndex[heapSize] = index;
                    heapName[heapSize] = (byte) (fromName ? 1 : 0);
                    filenameHits += fromName ? 1 : 0;
                    siftUp(heapScore, heapIndex, heapName, heapSize);
                    heapSize++;
                } else if (isBetter(score, index, heapScore[0], heapIndex[0])) {
                    filenameHits -= heapName[0] != 0 ? 1 : 0;
                    heapScore[0] = score;
                    heapIndex[0] = index;
                    heapName[0] = (byte) (fromName ? 1 : 0);
                    filenameHits += fromName ? 1 : 0;
                    siftDown(heapScore, heapIndex, heapName, heapSize);
                }
            }
            index++;
        }

        List<RankedHit> ranked = new ArrayList<>(heapSize);
        for (int i = 0; i < heapSize; i++) {
            ranked.add(new RankedHit(heapScore[i], heapIndex[i], files.get(heapIndex[i])));
        }
        ranked.sort((a, b) -> {
            int cmp = Integer.compare(b.score(), a.score());
            return cmp != 0 ? cmp : Integer.compare(a.index(), b.index());
        });
        List<FileCacheQuery.CachedFile> result = new ArrayList<>(heapSize);
        for (RankedHit hit : ranked) {
            result.add(hit.file());
        }
        return result;
    }

    /** True when {@code (score, index)} ranks ahead of the current worst heap entry. */
    private static boolean isBetter(int score, int index, int otherScore, int otherIndex) {
        return score > otherScore || (score == otherScore && index < otherIndex);
    }

    /** Sifts the worst entry to the root: lower score, then higher index is worse. */
    private static void siftUp(int[] scores, int[] indices, byte[] names, int child) {
        int score = scores[child];
        int index = indices[child];
        byte name = names[child];
        while (child > 0) {
            int parent = (child - 1) >>> 1;
            if (!isBetter(scores[parent], indices[parent], score, index)) {
                break;
            }
            scores[child] = scores[parent];
            indices[child] = indices[parent];
            names[child] = names[parent];
            child = parent;
        }
        scores[child] = score;
        indices[child] = index;
        names[child] = name;
    }

    private static void siftDown(int[] scores, int[] indices, byte[] names, int size) {
        int score = scores[0];
        int index = indices[0];
        byte name = names[0];
        int parent = 0;
        int half = size >>> 1;
        while (parent < half) {
            int child = (parent << 1) + 1;
            int right = child + 1;
            if (right < size && isBetter(scores[child], indices[child],
                    scores[right], indices[right])) {
                child = right;
            }
            if (isBetter(scores[child], indices[child], score, index)) {
                break;
            }
            scores[parent] = scores[child];
            indices[parent] = indices[child];
            names[parent] = names[child];
            parent = child;
        }
        scores[parent] = score;
        indices[parent] = index;
        names[parent] = name;
    }

    private record RankedHit(int score, int index, FileCacheQuery.CachedFile file) {
    }
}
