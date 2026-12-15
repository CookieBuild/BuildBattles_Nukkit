package com.cookiebuild.buildbattles.gallery;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import com.cookiebuild.buildbattles.map.PlotBounds;

/**
 * Captures finished plots for the public gallery and owns every gallery
 * database call. Blocks are read on the server thread in one bounded pass per
 * plot; compression and SQL always run asynchronously. A failure is logged once
 * and never reaches the match; while migration 0024 is missing the gallery is
 * skipped quietly (one warning, retried every ten minutes).
 */
public final class BuildGalleryService {
    public static final String DEFAULT_HOST = "cookie-build.com";
    private static final Duration MISSING_TABLE_BACKOFF = Duration.ofMinutes(10);

    private final JavaPlugin plugin;
    private final PostgresBuildGalleryRepository repository = new PostgresBuildGalleryRepository();
    private final Set<String> warnings = ConcurrentHashMap.newKeySet();
    private final NamespacedKey likeTotalKey;
    private final GalleryReceipts receipts = new GalleryReceipts();
    // Queue settings and inserts in player-request order without blocking the game thread.
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> writes = new ConcurrentHashMap<>();
    private final Set<UUID> unknownAtStart = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Boolean> preferences = new ConcurrentHashMap<>();
    private final Set<UUID> hideNow = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> changes = new ConcurrentHashMap<>();
    private long revision;

    private volatile Instant disabledUntil = Instant.EPOCH;

    /** One plot read from the world; {@code builtBlocks} counts non-air blocks above the floor. */
    public record CapturedPlot(UUID playerId, BuildPayload payload, int builtBlocks) {
        public boolean eligible() {
            return GalleryCapturePolicy.eligible(builtBlocks);
        }

        /** {@code buildbattle_builds.block_count}: blocks placed ("blocs posés"), same count as eligibility. */
        public int blockCount() {
            return GalleryCapturePolicy.blockCount(builtBlocks);
        }
    }

    /** Match-wide labels of a capture; the match id is read when the row is written. */
    public record MatchContext(Supplier<UUID> matchId, String themeKey, String themeName,
            GalleryCapturePolicy.Outcome outcome, int builders) {
    }

    public enum OptOutResult { SAVED, UNAVAILABLE }

    public BuildGalleryService(JavaPlugin plugin) {
        this.plugin = plugin;
        this.likeTotalKey = new NamespacedKey(plugin, "gallery_like_total");
    }

    /** The result is already accounted for. Only delivery is postponed. */
    public void deferNotice(UUID owner, GalleryCapturePolicy.Result result, int blocks) {
        receipts.defer(owner, result, blocks, System.nanoTime());
    }

    java.util.List<GalleryReceipts.Notice> takeNotices(UUID owner) {
        return receipts.take(owner, System.nanoTime());
    }

    public String host() {
        return plugin.getConfig().getString("gallery.host", DEFAULT_HOST);
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("gallery.enabled", true);
    }

    /** Reads the exact capture box in one pass. Server thread only; the chunks must be loaded. */
    public static CapturedPlot capture(World world, PlotBounds bounds, UUID owner) {
        int minX = bounds.captureMinX();
        int minY = bounds.captureMinY();
        int minZ = bounds.captureMinZ();
        int sizeX = bounds.captureSizeX();
        int sizeY = bounds.captureSizeY();
        int sizeZ = bounds.captureSizeZ();
        BuildPayload.Builder builder = new BuildPayload.Builder(sizeX, sizeY, sizeZ);
        int built = 0;
        for (int y = 0; y < sizeY; y++) {
            int worldY = minY + y;
            if (worldY < world.getMinHeight() || worldY >= world.getMaxHeight()) continue;
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    Block block = world.getBlockAt(minX + x, worldY, minZ + z);
                    Material type = block.getType();
                    if (type.isAir()) continue;
                    builder.set(x, y, z, block.getBlockData().getAsString());
                    if (bounds.isBuildArea(minX + x, worldY, minZ + z)) built++;
                }
            }
        }
        return new CapturedPlot(owner, builder.build(), built);
    }

    /**
     * Captures now when every chunk of the box is loaded (the usual case at
     * match end), otherwise loads them asynchronously and captures on the
     * server thread afterwards, provided the arena still exists.
     *
     * @return the plot when it was captured synchronously, else null
     */
    public CapturedPlot captureWhenLoaded(World world, PlotBounds bounds, UUID owner,
            Consumer<CapturedPlot> onCaptured, Runnable onFailure) {
        List<long[]> chunks = new ArrayList<>();
        boolean loaded = true;
        for (int chunkX = bounds.captureMinX() >> 4;
                chunkX <= (bounds.captureMinX() + bounds.captureSizeX() - 1) >> 4; chunkX++) {
            for (int chunkZ = bounds.captureMinZ() >> 4;
                    chunkZ <= (bounds.captureMinZ() + bounds.captureSizeZ() - 1) >> 4; chunkZ++) {
                chunks.add(new long[] { chunkX, chunkZ });
                loaded &= world.isChunkLoaded(chunkX, chunkZ);
            }
        }
        if (loaded) {
            CapturedPlot plot = capture(world, bounds, owner);
            onCaptured.accept(plot);
            return plot;
        }
        CompletableFuture<?>[] loads = chunks.stream()
                .map(chunk -> world.getChunkAtAsync((int) chunk[0], (int) chunk[1], false))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(loads).whenComplete((ignored, error) -> runOnServerThread(() -> {
            if (error != null || Bukkit.getWorld(world.getKey()) != world
                    || loads.length == 0 || java.util.Arrays.stream(loads).anyMatch(load -> load.getNow(null) == null)) {
                warnOnce("chunk-load", "Gallery capture skipped: plot chunks unavailable");
                onFailure.run();
                return;
            }
            try {
                onCaptured.accept(capture(world, bounds, owner));
            } catch (RuntimeException failure) {
                handleFailure("capture-blocks", failure);
                onFailure.run();
            }
        }));
        return null;
    }

    /** Compresses and inserts asynchronously; {@code onSaved} runs on the server thread. */
    public void submit(CapturedPlot plot, MatchContext context, Integer placement,
            Consumer<PostgresBuildGalleryRepository.Inserted> onSaved, Runnable onFailure) {
        if (plot == null || !plot.eligible() || !enabled() || paused()) {
            onFailure.run();
            return;
        }
        long version = revision(plot.playerId());
        boolean forcePrivate = hidden(plot.playerId()) || unknownAtStart.contains(plot.playerId());
        serial(plot.playerId(), () -> {
            try {
                byte[] data = plot.payload().gzip();
                if (data.length > BuildPayload.MAX_COMPRESSED_BYTES) {
                    warnOnce("too-large", "Gallery capture skipped: payload of " + data.length
                            + " bytes exceeds " + BuildPayload.MAX_COMPRESSED_BYTES);
                    runOnServerThread(onFailure);
                    return;
                }
                PostgresBuildGalleryRepository.Inserted inserted = repository.insert(
                        new PostgresBuildGalleryRepository.BuildRow(UUID.randomUUID(), plot.playerId(),
                                context.matchId().get(), context.themeKey(), context.themeName(), context.outcome(),
                                GalleryCapturePolicy.placement(context.outcome(), placement), context.builders(),
                                plot.blockCount(), plot.payload().sizeX(), plot.payload().sizeY(),
                                plot.payload().sizeZ(), data),
                        ShortCodes::next, forcePrivate || hidden(plot.playerId()));
                plugin.getLogger().info("Gallery build saved: status=" + inserted.status()
                        + " placed_blocks=" + plot.blockCount() + " bytes=" + data.length);
                runOnServerThread(() -> {
                    // A more recent opt-out supersedes an already committed public insert.
                    if (inserted.published() && (version != revision(plot.playerId()) || hidden(plot.playerId()))) {
                        onSaved.accept(new PostgresBuildGalleryRepository.Inserted(inserted.id(), null,
                                GalleryCapturePolicy.STATUS_PRIVATE));
                    } else onSaved.accept(inserted);
                });
            } catch (RuntimeException error) {
                handleFailure("capture", error);
                runOnServerThread(onFailure);
            }
        });
    }

    /** {@code /bb galerie on|off}; {@code onDone} runs on the server thread. */
    public void setOptOut(UUID playerId, boolean optOut, Consumer<OptOutResult> onDone) {
        long version = ++revision;
        changes.put(playerId, version);
        if (optOut) {
            hideNow.add(playerId);
            preferences.put(playerId, true);
        }
        serial(playerId, () -> {
            OptOutResult result;
            try {
                repository.setOptOut(playerId, optOut);
                if (version == revision(playerId)) {
                    preferences.put(playerId, optOut);
                    unknownAtStart.remove(playerId);
                    hideNow.remove(playerId);
                }
                result = OptOutResult.SAVED;
            } catch (RuntimeException error) {
                handleFailure("opt-out", error);
                result = OptOutResult.UNAVAILABLE;
            }
            OptOutResult done = result;
            runOnServerThread(() -> {
                if (version == revision(playerId)) onDone.accept(done);
            });
        });
    }

    public long revision(UUID id) { return changes.getOrDefault(id, 0L); }

    public boolean hidden(UUID id) { return hideNow.contains(id); }

    /** The first visible choice must precede editing, including an instant late join.
     * With no confirmed setting this particular build stays private until explicit opt-in. */
    public boolean beginBuild(UUID playerId) {
        Boolean optedOut = preferences.get(playerId);
        if (optedOut == null) unknownAtStart.add(playerId);
        else unknownAtStart.remove(playerId);
        return optedOut == null || optedOut || hidden(playerId);
    }

    public void forget(UUID id) {
        preferences.remove(id);
        // Retain a failed privacy request until a later successful explicit choice.
        if (!writes.containsKey(id) && !hidden(id)) changes.remove(id);
    }

    /** Absent settings are private. Null means the database could not be checked. */
    public void readOptOut(UUID playerId, Consumer<Boolean> onDone) {
        long version = revision(playerId);
        serial(playerId, () -> {
            Boolean result;
            try {
                result = hidden(playerId) || repository.optOut(playerId).orElse(true);
            } catch (RuntimeException error) {
                handleFailure("opt-out-read", error);
                result = null;
            }
            Boolean done = result;
            runOnServerThread(() -> {
                if (version == revision(playerId)) {
                    if (done != null && Bukkit.getPlayer(playerId) != null) preferences.put(playerId, done);
                    onDone.accept(done);
                }
            });
        });
    }

    public void recent(UUID playerId, Consumer<PostgresBuildGalleryRepository.OwnerPage> onDone) {
        long version = revision(playerId);
        serial(playerId, () -> {
            try {
                var page = repository.recent(playerId);
                runOnServerThread(() -> {
                    if (version != revision(playerId)) return;
                    if (!hidden(playerId) && Bukkit.getPlayer(playerId) != null) {
                        preferences.put(playerId, page.privateByDefault());
                    }
                    onDone.accept(page);
                });
            } catch (RuntimeException failure) {
                handleFailure("recent", failure);
                runOnServerThread(() -> onDone.accept(null));
            }
        });
    }

    private void serial(UUID playerId, Runnable work) {
        CompletableFuture<Void> next = writes.compute(playerId, (key, previous) -> {
            CompletableFuture<Void> ready = previous == null ? CompletableFuture.completedFuture(null)
                    : previous.handle((ignored, error) -> null);
            return ready.thenRunAsync(work, task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task));
        });
        next.whenComplete((ignored, error) -> {
            writes.remove(playerId, next);
            if (error != null) warnOnce("gallery-worker", "Gallery task failed: " + error.getClass().getName());
        });
    }

    /** Join notice of new likes; the last notified total lives in the player's Paper data. */
    public void checkNewLikes(Player player, java.util.function.LongConsumer onNewLikes) {
        if (player == null || !enabled() || paused()) return;
        UUID playerId = player.getUniqueId();
        runAsync(() -> {
            long total;
            try {
                total = repository.totalLikes(playerId);
            } catch (RuntimeException error) {
                handleFailure("likes", error);
                return;
            }
            runOnServerThread(() -> {
                Player online = Bukkit.getPlayer(playerId);
                if (online == null) return;
                var data = online.getPersistentDataContainer();
                long stored = data.getOrDefault(likeTotalKey, PersistentDataType.LONG, 0L);
                long fresh = LikeNoticePolicy.newLikes(stored, total);
                data.set(likeTotalKey, PersistentDataType.LONG, LikeNoticePolicy.nextStoredTotal(total));
                if (fresh > 0) onNewLikes.accept(fresh);
            });
        });
    }

    private boolean paused() {
        return Instant.now().isBefore(disabledUntil);
    }

    private void handleFailure(String operation, RuntimeException error) {
        if (PostgresBuildGalleryRepository.isMissingTable(error)) {
            disabledUntil = Instant.now().plus(MISSING_TABLE_BACKOFF);
            warnOnce("missing-table", "Build Battle gallery tables are missing (website migration 0024 not "
                    + "applied yet); gallery features are skipped and retried every 10 minutes");
            return;
        }
        String message = PostgresBuildGalleryRepository.rootMessage(error);
        warnOnce(operation + ":" + message, "Build Battle gallery " + operation + " failed: " + message);
    }

    private void warnOnce(String key, String warning) {
        if (warnings.size() > 200) warnings.clear();
        if (warnings.add(key)) plugin.getLogger().warning(warning);
    }

    private void runAsync(Runnable work) {
        if (!plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, work);
        } catch (RuntimeException error) {
            warnOnce("schedule", "Could not schedule a gallery task: " + error.getMessage());
        }
    }

    private void runOnServerThread(Runnable work) {
        if (Bukkit.isPrimaryThread()) {
            work.run();
            return;
        }
        if (!plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, work);
        } catch (RuntimeException ignored) {
            // Shutting down: in-game feedback is best effort.
        }
    }
}
