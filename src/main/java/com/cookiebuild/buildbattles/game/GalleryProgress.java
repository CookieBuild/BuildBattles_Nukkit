package com.cookiebuild.buildbattles.game;

import org.bukkit.World;
import com.cookiebuild.buildbattles.gallery.GalleryCapturePolicy;
import com.cookiebuild.buildbattles.map.PlotBounds;

final class GalleryProgress {
    private GalleryProgress() { }

    interface BlockProbe { boolean present(int x, int y, int z); }

    static int count(PlotBounds bounds, World world) {
        for (int x = bounds.minBlockX() >> 4; x <= bounds.maxBlockX() >> 4; x++) {
            for (int z = bounds.minBlockZ() >> 4; z <= bounds.maxBlockZ() >> 4; z++) {
                if (!world.isChunkLoaded(x, z)) return -1;
            }
        }
        return count(bounds, (x, y, z) -> y >= world.getMinHeight() && y < world.getMaxHeight()
                && !world.getBlockAt(x, y, z).getType().isAir());
    }

    static int count(PlotBounds bounds, BlockProbe probe) {
        int count = 0;
        for (int y = bounds.floorY() + 1; y < bounds.captureMinY() + bounds.captureSizeY(); y++) {
            for (int x = bounds.minBlockX(); x <= bounds.maxBlockX(); x++) {
                for (int z = bounds.minBlockZ(); z <= bounds.maxBlockZ(); z++) {
                    if (bounds.isBuildArea(x, y, z) && probe.present(x, y, z)
                            && ++count >= GalleryCapturePolicy.MIN_BUILT_BLOCKS) return count;
                }
            }
        }
        return count;
    }
}
