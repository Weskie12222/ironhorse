package com.ironhorse;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Small helpers. Entities are spawned with vanilla /summon so the mod needs no client code. */
final class Util {
	/** Everything the mod spawns carries this per-session tag; leftovers from older sessions are removed on load. */
	static final String SESSION = "ihs_" + Long.toHexString(ThreadLocalRandom.current().nextLong());
	/** Height of a small armor stand = where riders (the visual block displays) are attached. */
	static final double SEAT = 0.9875;
	/** While true, spawned entities get the permanent "ihp" tag instead of the per-session tags (player trains). */
	static boolean persistent = false;

	private Util() {}

	static String uuidNbt(UUID u) {
		long m = u.getMostSignificantBits(), l = u.getLeastSignificantBits();
		return "[I;" + (int) (m >> 32) + "," + (int) m + "," + (int) (l >> 32) + "," + (int) l + "]";
	}

	static void run(MinecraftServer server, String command) {
		CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
		server.getCommands().performPrefixedCommand(src, command);
	}

	static void summon(ServerLevel level, String type, double x, double y, double z, UUID id, String extraNbt) {
		String cmd = String.format(Locale.ROOT,
				"execute in minecraft:overworld run summon %s %.3f %.3f %.3f {UUID:%s,Tags:[%s]%s}",
				type, x, y, z, uuidNbt(id), tags(false), extraNbt.isEmpty() ? "" : "," + extraNbt);
		run(level.getServer(), cmd);
	}

	static void sound(ServerLevel level, String sound, Vec3 at, float volume, float pitch) {
		run(level.getServer(), String.format(Locale.ROOT,
				"execute in minecraft:overworld run playsound %s master @a %.2f %.2f %.2f %.2f %.2f",
				sound, at.x, at.y, at.z, volume, pitch));
	}

	/** A block_display passenger: a box of the given size centered at (cx,cy,cz) relative to the rail top. */
	static String box(String block, double cx, double cy, double cz, double sx, double sy, double sz, float yaw) {
		return String.format(Locale.ROOT,
				"{id:\"minecraft:block_display\",Tags:[%s],Rotation:[%.1ff,0.0f],view_range:3.0f,"
						+ "block_state:{Name:\"minecraft:%s\"},transformation:{left_rotation:[0f,0f,0f,1f],"
						+ "right_rotation:[0f,0f,0f,1f],translation:[%.3ff,%.3ff,%.3ff],scale:[%.3ff,%.3ff,%.3ff]}}",
				tags(true), yaw, block, cx - sx / 2, cy - sy / 2 - SEAT, cz - sz / 2, sx, sy, sz);
	}

	static String tags(boolean visual) {
		String base = persistent ? "\"ihp\"" : "\"ih\",\"" + SESSION + "\"";
		return visual ? base + ",\"ihv\"" : base;
	}

	static Entity get(ServerLevel level, UUID id) {
		if (id == null) return null;
		Entity e = level.getEntity(id);
		return (e == null || e.isRemoved()) ? null : e;
	}

	static void tellNear(ServerLevel level, Vec3 at, double radius, String msg) {
		for (ServerPlayer p : level.players()) {
			if (p.distanceToSqr(at.x, at.y, at.z) <= radius * radius) {
				p.sendSystemMessage(Component.literal(msg));
			}
		}
	}

	/** Discards an entity together with any visual passengers. */
	static void discardAll(Entity e) {
		if (e == null) return;
		for (Entity p : new java.util.ArrayList<>(e.getPassengers())) {
			if (p.getTags().contains("ihv")) p.discard();
		}
		e.discard();
	}
}
