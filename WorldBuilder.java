package com.ironhorse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Finds flat-ish land near spawn and lays the delivery loop plus a station with a platform. */
final class WorldBuilder {
	/** Half-size of the square loop. */
	static final int R = 28;

	private WorldBuilder() {}

	/** @return {centerX, trackY, centerZ} */
	static int[] findSite(ServerLevel level) {
		for (int ring = 0; ring <= 6; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
					int[] site = evaluate(level, dx * 48, dz * 48);
					if (site != null) return site;
				}
			}
		}
		int[] site = evaluate(level, 0, 0, true);
		return site != null ? site : new int[] { 0, level.getSeaLevel() + 1, 0 };
	}

	private static int[] evaluate(ServerLevel level, int cx, int cz) {
		return evaluate(level, cx, cz, false);
	}

	private static int[] evaluate(ServerLevel level, int cx, int cz, boolean force) {
		List<Integer> heights = new ArrayList<>();
		int[][] samples = { { 0, 0 }, { -R, -R }, { R, -R }, { -R, R }, { R, R }, { 0, -R }, { 0, R }, { -R, 0 }, { R, 0 } };
		for (int[] s : samples) {
			int x = cx + s[0], z = cz + s[1];
			int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			BlockState below = level.getBlockState(new BlockPos(x, h - 1, z));
			if (!force && !below.getFluidState().isEmpty()) return null; // water / lava
			heights.add(h);
		}
		Collections.sort(heights);
		int min = heights.get(0), max = heights.get(heights.size() - 1);
		if (!force && max - min > 9) return null;
		int y = Math.max(heights.get(heights.size() / 2), level.getSeaLevel() + 1);
		return new int[] { cx, y, cz };
	}

	static void build(ServerLevel level, int cx, int y, int cz) {
		BlockState track = IronHorse.TRAIN_TRACK.defaultBlockState();
		for (int x = cx - R; x <= cx + R; x++) {
			cell(level, x, y, cz - R, track);
			cell(level, x, y, cz + R, track);
		}
		for (int z = cz - R + 1; z <= cz + R - 1; z++) {
			cell(level, cx - R, y, z, track);
			cell(level, cx + R, y, z, track);
		}
		// Station platform on the outside of the south side.
		BlockState slab = Blocks.STONE_BRICK_SLAB.defaultBlockState();
		for (int x = cx - 4; x <= cx + 13; x++) {
			for (int dz = 1; dz <= 2; dz++) {
				cell(level, x, y, cz + R + dz, slab);
			}
		}
		for (int x : new int[] { cx - 4, cx + 13 }) {
			set(level, x, y, cz + R + 2, Blocks.COBBLESTONE_WALL.defaultBlockState());
			set(level, x, y + 1, cz + R + 2, Blocks.COBBLESTONE_WALL.defaultBlockState());
			set(level, x, y + 2, cz + R + 2, Blocks.LANTERN.defaultBlockState());
		}
		set(level, cx + 9, y, cz + R + 2, Blocks.BARREL.defaultBlockState());
		set(level, cx + 10, y, cz + R + 2, Blocks.BARREL.defaultBlockState());
	}

	/** Forces the chunks under the loop to stay loaded so the train always runs. */
	static void forceLoad(ServerLevel level, int cx, int cz) {
		for (int chunkX = (cx - R - 4) >> 4; chunkX <= (cx + R + 4) >> 4; chunkX++) {
			for (int chunkZ = (cz - R - 4) >> 4; chunkZ <= (cz + R + 4) >> 4; chunkZ++) {
				level.setChunkForced(chunkX, chunkZ, true);
			}
		}
	}

	private static void cell(ServerLevel level, int x, int y, int z, BlockState top) {
		for (int dy = 1; dy <= 5; dy++) {
			BlockPos p = new BlockPos(x, y + dy, z);
			if (!level.getBlockState(p).isAir()) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
		}
		for (int yy = y - 1; yy > y - 40; yy--) {
			BlockPos p = new BlockPos(x, yy, z);
			BlockState s = level.getBlockState(p);
			boolean ground = s.blocksMotion() && s.getFluidState().isEmpty() && !s.is(BlockTags.LEAVES);
			if (ground) break;
			level.setBlock(p, Blocks.COBBLESTONE.defaultBlockState(), Block.UPDATE_ALL);
		}
		set(level, x, y, z, top);
	}

	private static void set(ServerLevel level, int x, int y, int z, BlockState state) {
		level.setBlock(new BlockPos(x, y, z), state, Block.UPDATE_ALL);
	}
}
