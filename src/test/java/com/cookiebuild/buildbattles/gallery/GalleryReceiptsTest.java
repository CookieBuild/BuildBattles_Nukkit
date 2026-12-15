package com.cookiebuild.buildbattles.gallery;

import java.util.UUID;

import static com.cookiebuild.buildbattles.gallery.GalleryCapturePolicy.Result.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class GalleryReceiptsTest {
    private final GalleryReceipts receipts = new GalleryReceipts();
    private final UUID owner = UUID.randomUUID();

    @Test
    void canOnlyBeClaimedByTheOwnerAndOnlyOnce() {
        receipts.defer(owner, PUBLIC, 20, 1);
        assertTrue(receipts.take(UUID.randomUUID(), 2).isEmpty());
        var first = receipts.take(owner, 3);
        assertEquals(1, first.size());
        assertEquals("bb.gallery.saved_return", first.getFirst().key());
        assertTrue(receipts.take(owner, 4).isEmpty());
    }

    @Test
    void noDelayedPublicationClaimOrLinkEvenAfterChangesToVisibility() {
        var hiddenAfterSave = GalleryReceipts.Notice.of(PUBLIC, 27);
        assertEquals(GalleryReceipts.Notice.of(PRIVATE, 27), hiddenAfterSave);
        assertEquals(new GalleryReceipts.Notice("bb.gallery.saved_return", 27), hiddenAfterSave);
    }

    @Test
    void distinctResultsKeepOrderAndErrorsNeverPromiseStorage() {
        receipts.defer(owner, FAILED, -1, 0);
        receipts.defer(owner, FAILED, 35, 1);
        receipts.defer(owner, SMALL, 18, 2);
        receipts.defer(owner, SMALL, 19, 3);
        receipts.defer(owner, PRIVATE, 20, 4);
        var results = receipts.take(owner, 5);
        assertEquals(java.util.List.of("bb.gallery.failed", "bb.gallery.failed", "bb.gallery.missing",
                        "bb.gallery.missing_one", "bb.gallery.saved_return"),
                results.stream().map(GalleryReceipts.Notice::key).toList());
        assertEquals(19, results.get(3).blocks());
    }

    @Test
    void expiryIsPerCreationAndTheQueueIsBounded() {
        receipts.defer(owner, PUBLIC, 24, 0);
        receipts.defer(owner, PRIVATE, 28, 1);
        var notices = receipts.take(owner, GalleryReceipts.LIFETIME);
        assertEquals(1, notices.size());
        assertEquals(28, notices.getFirst().blocks());
        for (int i = 0; i <= GalleryReceipts.CAPACITY; i++) {
            receipts.defer(owner, PUBLIC, 20 + i, GalleryReceipts.LIFETIME + i);
        }
        var overflow = receipts.take(owner, GalleryReceipts.LIFETIME + GalleryReceipts.CAPACITY);
        assertEquals(GalleryReceipts.CAPACITY, overflow.size());
        assertEquals(21, overflow.getFirst().blocks());
    }
}
