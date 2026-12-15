package com.cookiebuild.buildbattles.game;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.SplittableRandom;

/** Preassigned pairwise crossover for the same Paris weekday/hour in consecutive weeks. */
record SoloStartExperiment(boolean fast, String slot) {
    private static final LocalDate EPOCH = LocalDate.of(2026, 1, 5);
    private static final long SEED = 0x43424c4f434bL;

    static SoloStartExperiment at(Instant instant, String mode) {
        var local = instant.atZone(ZoneId.of("Europe/Paris"));
        long days = ChronoUnit.DAYS.between(EPOCH, local.toLocalDate());
        int hourOfWeek = Math.floorMod(days, 7) * 24 + local.getHour();
        long pair = Math.floorDiv(days, 14);
        boolean balanced = new SplittableRandom(SEED + 168 * pair + hourOfWeek).nextBoolean()
                ^ (Math.floorMod(days, 14) >= 7);
        boolean fast = "fast".equalsIgnoreCase(mode) || "balanced".equalsIgnoreCase(mode) && balanced;
        return new SoloStartExperiment(fast, local.toLocalDate() + "T" + local.getHour());
    }

    String arm() { return fast ? "fast" : "control"; }
}
