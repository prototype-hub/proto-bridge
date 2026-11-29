package com.gaiys.proto.prototypehub.service;

import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.storage.extractor.SecureZipExtractor;
import com.gaiys.proto.prototypehub.storage.paths.SafePaths;
import com.gaiys.proto.prototypehub.storage.video.RevisionVideoFiles;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionSynchronization;
import org.springframework.transaction.reactive.TransactionSynchronizationManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/** 私有不可变视频/字幕候选：流式有界写入，事务结果未知时保留原文件。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PrototypeRevisionVideoFileService {
    private final PrototypeHubStorageProperties properties;
    private final FileWork work;
    private final FileCleanupService cleanup;
    private final TransactionalOperator transactions;

    public record Candidate(
            String path, String fileName, long size, String sha256, long durationMs) {}

    public record Stored<T>(T response, String storagePath) {}

    public <T> Mono<T> uploadVideo(
            String project,
            String version,
            FilePart file,
            Function<Candidate, Mono<Stored<T>>> operation) {
        return upload(project, version, file, false, 0, operation);
    }

    public <T> Mono<T> uploadCaption(
            String project,
            String version,
            FilePart file,
            long durationMs,
            Function<Candidate, Mono<Stored<T>>> operation) {
        return upload(project, version, file, true, durationMs, operation);
    }

    private <T> Mono<T> upload(
            String project,
            String version,
            FilePart file,
            boolean caption,
            long durationMs,
            Function<Candidate, Mono<Stored<T>>> operation) {
        return Mono.defer(
                        () -> {
                            String name = RevisionVideoFiles.filename(file.filename(), caption);
                            String path =
                                    "projects/"
                                            + SafePaths.id(project)
                                            + "/videos/"
                                            + PrototypeShareService.random()
                                            + "/content";
                            Attempt attempt = new Attempt();
                            return Mono.usingWhen(
                                    Mono.just(attempt),
                                    owned ->
                                            write(
                                                            project,
                                                            path,
                                                            name,
                                                            file,
                                                            caption,
                                                            durationMs,
                                                            owned)
                                                    .flatMap(
                                                            candidate ->
                                                                    TransactionSynchronizationManager
                                                                            .forCurrentTransaction()
                                                                            .flatMap(
                                                                                    manager ->
                                                                                            owned
                                                                                                            .enlist(
                                                                                                                    manager)
                                                                                                    ? operation
                                                                                                            .apply(
                                                                                                                    candidate)
                                                                                                            .doOnNext(
                                                                                                                    result ->
                                                                                                                            owned
                                                                                                                                    .candidateOwned(
                                                                                                                                            path
                                                                                                                                                    .equals(
                                                                                                                                                            result
                                                                                                                                                                    .storagePath())))
                                                                                                            .map(
                                                                                                                    Stored
                                                                                                                            ::response)
                                                                                                    : Mono
                                                                                                            .empty())
                                                                            .doOnCancel(
                                                                                    owned
                                                                                            ::closeBeforeEnlistment)
                                                                            .as(
                                                                                    transactions
                                                                                            ::transactional)),
                                    owned -> release(project, version, path, owned),
                                    (owned, error) -> release(project, version, path, owned),
                                    owned -> release(project, version, path, owned));
                        })
                .checkpoint("prototype-hub/video/file-upload");
    }

    private Mono<Candidate> write(
            String project,
            String path,
            String name,
            FilePart file,
            boolean caption,
            long durationMs,
            Attempt attempt) {
        AtomicLong size = new AtomicLong();
        long limit =
                caption ? RevisionVideoFiles.MAX_CAPTION_BYTES : RevisionVideoFiles.MAX_VIDEO_BYTES;
        return work.call(
                        () -> {
                            if (!attempt.beginWriting()) throw new CancellationException();
                            try {
                                Path target =
                                        SafePaths.videoFile(properties.getRoot(), project, path);
                                Files.createDirectories(target.getParent().getParent());
                                Files.createDirectory(target.getParent());
                                attempt.ownDirectory();
                                Files.createFile(target);
                                return target;
                            } finally {
                                attempt.completeWriting();
                            }
                        })
                .flatMap(
                        target ->
                                file.content()
                                        // One in-flight bounded disk write; rejected/queued pooled
                                        // buffers are released too.
                                        .concatMap(
                                                buffer ->
                                                        append(
                                                                target, buffer, size, limit,
                                                                attempt),
                                                1)
                                        .doOnDiscard(DataBuffer.class, DataBufferUtils::release)
                                        .then(
                                                work.call(
                                                        () ->
                                                                inspect(
                                                                        target,
                                                                        path,
                                                                        name,
                                                                        size.get(),
                                                                        caption,
                                                                        durationMs,
                                                                        attempt))))
                .onErrorMap(
                        java.io.IOException.class,
                        ignored ->
                                caption
                                        ? RevisionVideoFiles.captionInvalid()
                                        : RevisionVideoFiles.invalid());
    }

    private Mono<Void> append(
            Path target, DataBuffer buffer, AtomicLong size, long limit, Attempt attempt) {
        AtomicInteger phase = new AtomicInteger();
        return work.run(
                        () -> {
                            if (!phase.compareAndSet(0, 1)) return;
                            boolean writing = attempt.beginWriting();
                            try {
                                if (!writing) throw new CancellationException();
                                long total = size.addAndGet(buffer.readableByteCount());
                                if (total > limit) throw RevisionVideoFiles.tooLarge();
                                try (var input = buffer.asInputStream(false);
                                        var output =
                                                Files.newOutputStream(
                                                        target,
                                                        StandardOpenOption.APPEND,
                                                        LinkOption.NOFOLLOW_LINKS)) {
                                    input.transferTo(output);
                                }
                            } finally {
                                DataBufferUtils.release(buffer);
                                phase.set(2);
                                if (writing) attempt.completeWriting();
                            }
                        })
                .doFinally(
                        ignored -> {
                            // Cancellation may precede scheduler execution; running workers retain
                            // the buffer until finally.
                            if (phase.compareAndSet(0, 2)) DataBufferUtils.release(buffer);
                        });
    }

    private Candidate inspect(
            Path target,
            String path,
            String name,
            long size,
            boolean caption,
            long durationMs,
            Attempt attempt)
            throws java.io.IOException {
        if (!attempt.beginWriting()) throw new CancellationException();
        try {
            if (size < 1)
                throw caption ? RevisionVideoFiles.captionInvalid() : RevisionVideoFiles.invalid();
            if (Files.size(target) != size) throw RevisionVideoFiles.invalid();
            if (caption) RevisionVideoFiles.inspectCaption(target, durationMs);
            else durationMs = RevisionVideoFiles.inspectVideo(target);
            return new Candidate(path, name, size, hash(target), durationMs);
        } finally {
            attempt.completeWriting();
        }
    }

    public Mono<ResponseEntity<Resource>> read(
            String project,
            String path,
            String fileName,
            long size,
            String sha256,
            boolean caption) {
        return work.<ResponseEntity<Resource>>call(
                        () -> {
                            Path file = SafePaths.videoFile(properties.getRoot(), project, path);
                            long limit =
                                    caption
                                            ? RevisionVideoFiles.MAX_CAPTION_BYTES
                                            : RevisionVideoFiles.MAX_VIDEO_BYTES;
                            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                                    || size < 1
                                    || size > limit
                                    || Files.size(file) != size
                                    || !hash(file).equals(sha256))
                                throw RevisionVideoFiles.missing();
                            return ResponseEntity.ok()
                                    .contentType(
                                            caption
                                                    ? MediaType.parseMediaType(
                                                            "text/vtt;charset=UTF-8")
                                                    : MediaType.parseMediaType("video/mp4"))
                                    .contentLength(size)
                                    .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                                    .header("X-Content-Type-Options", "nosniff")
                                    .header(
                                            "Content-Security-Policy",
                                            "sandbox; default-src 'none'")
                                    .header(
                                            HttpHeaders.CONTENT_DISPOSITION,
                                            ContentDisposition.attachment()
                                                    .filename(
                                                            RevisionVideoFiles.filename(
                                                                    fileName, caption),
                                                            StandardCharsets.UTF_8)
                                                    .build()
                                                    .toString())
                                    .body(new FileSystemResource(file));
                        })
                .onErrorMap(java.io.IOException.class, ignored -> RevisionVideoFiles.missing())
                .checkpoint("prototype-hub/video/file-read");
    }

    public Mono<Void> delete(String project, String path) {
        return work.run(
                () ->
                        SecureZipExtractor.deleteRecursively(
                                SafePaths.videoFile(properties.getRoot(), project, path)
                                        .getParent()));
    }

    Mono<Void> release(String project, String version, String path, Attempt attempt) {
        return Mono.defer(
                () -> {
                    attempt.closeBeforeEnlistment();
                    // Physical worker completion precedes cleanup, even when the HTTP subscriber
                    // cancelled.
                    return attempt.closeWriting()
                            .then(attempt.completion.asMono())
                            .flatMap(
                                    outcome -> {
                                        if (!attempt.ownsDirectory()
                                                || outcome.status()
                                                        == TransactionSynchronization.STATUS_UNKNOWN
                                                || outcome.status()
                                                                == TransactionSynchronization
                                                                        .STATUS_COMMITTED
                                                        && outcome.owned()) return Mono.empty();
                                        return delete(project, path)
                                                .onErrorResume(
                                                        error -> {
                                                            log.warn(
                                                                    "Video cleanup pending: errorType={}",
                                                                    error.getClass()
                                                                            .getSimpleName());
                                                            return cleanup.enqueueVideoFile(
                                                                    project, version, path);
                                                        });
                                    });
                });
    }

    private static String hash(Path file) throws java.io.IOException {
        var digest = PrototypeCreationReceiptService.sha256();
        try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private record Outcome(int status, boolean owned) {}

    /** 单次上传状态；先等待物理finally和数据库afterCompletion，再判断是否删除文件。 */
    static final class Attempt {
        final Sinks.One<Outcome> completion = Sinks.one();
        private final Sinks.One<Void> writeCompletion = Sinks.one();
        private int writing;
        private boolean writeClosed;
        private boolean directory;
        private boolean enlisted;
        private boolean closed;
        private boolean owned;

        synchronized boolean beginWriting() {
            if (writeClosed) return false;
            writing++;
            return true;
        }

        synchronized void ownDirectory() {
            directory = true;
        }

        synchronized boolean ownsDirectory() {
            return directory;
        }

        void completeWriting() {
            boolean done;
            synchronized (this) {
                writing--;
                done = writeClosed && writing == 0;
            }
            if (done) writeCompletion.tryEmitEmpty();
        }

        Mono<Void> closeWriting() {
            boolean done;
            synchronized (this) {
                writeClosed = true;
                done = writing == 0;
            }
            if (done) writeCompletion.tryEmitEmpty();
            return writeCompletion.asMono();
        }

        synchronized boolean enlist(TransactionSynchronizationManager manager) {
            if (closed) return false;
            manager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public Mono<Void> afterCompletion(int status) {
                            boolean candidate;
                            synchronized (Attempt.this) {
                                candidate = owned;
                            }
                            completion.tryEmitValue(new Outcome(status, candidate));
                            return Mono.empty();
                        }
                    });
            enlisted = true;
            return true;
        }

        synchronized void candidateOwned(boolean value) {
            owned = value;
        }

        void closeBeforeEnlistment() {
            synchronized (this) {
                if (enlisted) return;
                closed = true;
            }
            completion.tryEmitValue(new Outcome(-1, false));
        }
    }
}
