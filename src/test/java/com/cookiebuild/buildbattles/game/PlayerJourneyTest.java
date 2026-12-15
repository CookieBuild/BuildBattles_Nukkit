package com.cookiebuild.buildbattles.game;

import static org.junit.jupiter.api.Assertions.*;
import com.cookiebuild.buildbattles.gallery.GalleryCapturePolicy;
import com.cookiebuild.buildbattles.map.PlotBounds;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerJourneyTest {
    @Test void eachParisHourHasOneFastSlotInItsPairAndUnknownFlagsFailClosed() {
        Instant first = Instant.parse("2026-01-05T00:00:00Z");
        for (int i = 0; i < 167; i++) {
            Instant at = first.plus(i, ChronoUnit.HOURS);
            var slot = SoloStartExperiment.at(at, "balanced");
            assertEquals(slot, SoloStartExperiment.at(at.plusSeconds(3599), "balanced"));
            assertNotEquals(slot.fast(), SoloStartExperiment.at(at.plus(7, ChronoUnit.DAYS), "balanced").fast());
            assertFalse(SoloStartExperiment.at(at, "bad").fast());
            assertTrue(SoloStartExperiment.at(at, "fast").fast());
        }
    }

    @Test void blocksAreCountedAboveFloorAndRecountedAfterRemovingOne() {
        PlotBounds bounds = new PlotBounds(10.5, 5.5, 10.5, 13, 20, 2);
        int y = bounds.floorY() + 1;
        assertEquals(0, GalleryProgress.count(bounds, (x, h, z) -> h < y || x > 23 || z < -3));
        assertEquals(20, GalleryProgress.count(bounds, (x, h, z) -> h == y && z == 5 && x >= 0 && x < 20));
        assertEquals(19, GalleryProgress.count(bounds, (x, h, z) -> h == y && z == 5 && x >= 1 && x < 20));
        assertEquals(20, GalleryProgress.count(bounds, (x, h, z) -> true));
    }

    @Test void aPublicLinkRequiresEnoughBlocksAndAConfirmedPublicInsert() {
        assertEquals(GalleryCapturePolicy.Result.SMALL, GalleryCapturePolicy.result(19, true, true));
        assertEquals(GalleryCapturePolicy.Result.FAILED, GalleryCapturePolicy.result(-1, false, false));
        assertEquals(GalleryCapturePolicy.Result.FAILED, GalleryCapturePolicy.result(20, false, true));
        assertEquals(GalleryCapturePolicy.Result.PRIVATE, GalleryCapturePolicy.result(20, true, false));
        assertEquals(GalleryCapturePolicy.Result.PUBLIC, GalleryCapturePolicy.result(20, true, true));
    }

    @Test void incompleteDuelsNeverGrantVictoryOrPlacement() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var owners = Map.of(0, a, 1, b);
        for (int first : new int[]{0, 1}) {
            VoteLedger ledger = new VoteLedger(owners);
            assertTrue(BuildResultRanking.calculate(owners, ledger, Set.of()).winners().isEmpty());
            assertEquals(VoteLedger.Result.SELF_VOTE, ledger.vote(first, owners.get(first), 5));
            assertEquals(VoteLedger.Result.ACCEPTED, ledger.vote(first, owners.get(1 - first), 1));
            assertEquals(VoteLedger.Result.ALREADY_VOTED, ledger.vote(first, owners.get(1 - first), 5));
            var result = BuildResultRanking.calculate(owners, ledger, Set.of());
            assertTrue(result.winners().isEmpty());
            assertTrue(result.entries().stream().allMatch(entry -> entry.placement() == 0));
            assertNull(result.winningPlot());
            assertFalse(BuildResultRanking.insufficientDuel(owners, ledger, Set.of(a)));
            ledger.vote(1 - first, owners.get(first), 4);
            var complete = BuildResultRanking.calculate(owners, ledger, Set.of());
            assertEquals(Set.of(owners.get(1 - first)), complete.winners());
        }
        VoteLedger tie = new VoteLedger(owners);
        tie.vote(0, b, 5);
        tie.vote(1, a, 5);
        assertEquals(Set.of(a, b), BuildResultRanking.calculate(owners, tie, Set.of()).winners());
    }
}
