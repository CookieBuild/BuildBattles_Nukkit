package com.cookiebuild.buildbattles.gallery;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Short-lived, server-thread-only delivery for results resolved while the owner was offline.
 * Only the match decides the outcome and records it, once per plot. A delayed notice never
 * carries a player, game, short code or visibility claim that could go stale.
 */
final class GalleryReceipts {
    static final int CAPACITY = 512;
    static final long LIFETIME = Duration.ofHours(24).toNanos();

    record Notice(String key, int blocks) {
        static Notice of(GalleryCapturePolicy.Result result, int blocks) {
            return new Notice(switch (result) {
                case PUBLIC, PRIVATE -> "bb.gallery.saved_return";
                case FAILED -> "bb.gallery.failed";
                case SMALL -> blocks == GalleryCapturePolicy.MIN_BUILT_BLOCKS - 1
                        ? "bb.gallery.missing_one" : "bb.gallery.missing";
            }, blocks);
        }
    }

    private record Pending(UUID owner, Notice notice, long at) { }

    private final ArrayDeque<Pending> pending = new ArrayDeque<>();

    void defer(UUID owner, GalleryCapturePolicy.Result result, int blocks, long now) {
        expire(now);
        if (pending.size() >= CAPACITY) pending.removeFirst();
        pending.addLast(new Pending(owner, Notice.of(result, blocks), now));
    }

    List<Notice> take(UUID owner, long now) {
        expire(now);
        if (pending.isEmpty()) return List.of();
        List<Notice> found = new ArrayList<>();
        for (var it = pending.iterator(); it.hasNext();) {
            Pending entry = it.next();
            if (entry.owner().equals(owner)) {
                found.add(entry.notice());
                it.remove();
            }
        }
        return found;
    }

    private void expire(long now) {
        while (!pending.isEmpty() && now - pending.getFirst().at() >= LIFETIME) pending.removeFirst();
    }
}
