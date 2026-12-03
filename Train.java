package com.ironhorse;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * The delivery train: locomotive + cargo car + guard coach, a guard, and ambush logic.
 * It runs on the grid of TrainTrack blocks. Autopilot when nobody drives, player control when
 * someone sits in the cab.
 */
final class Train {
	static final double CRUISE = 0.22, MAX = 0.45, ACCEL = 0.008, BRAKE = 0.03;
	static final int FUEL_MAX = 36000, COAL = 1600, DEPOT_MIN = 8000, DWELL = 400;
	static final int TRAIL_STEP_POINTS = 16; // 16 * 0.25 = 4 blocks between cars

	final BlockPos station;
	UUID loco = UUID.randomUUID(), cargoCar = UUID.randomUUID(), coach = UUID.randomUUID();
	/** true = the world's delivery train (cargo, guard, raids); false = a player-placed train. */
	boolean delivery = true;
	/** Player trains: run on their own when nobody drives. */
	boolean auto = true;
	UUID guard = UUID.randomUUID();

	BlockPos from, to;
	Direction heading = Direction.WEST;
	double t, speed;
	int fuel = FUEL_MAX, dwell = 100, laps, age, missing, nextRaid, guardTicks;
	boolean hasLeft, driven, dead;
	final ArrayList<double[]> trail = new ArrayList<>();
	double[] lastSample;
	final float[] lastYaw = new float[3];
	List<ItemStack> cargo = new ArrayList<>();
	Raid raid;
	UUID grudge;
	int grudgeTicks;
	int steer;

	record Step(BlockPos pos, Direction dir) {}

	Train(BlockPos station) {
		this.station = station;
		this.from = station;
		this.to = station;
	}

	// ---------------------------------------------------------------- spawning

	static Train spawn(ServerLevel level, BlockPos station) {
		return spawn(level, station, Direction.WEST, true);
	}

	/** Prefills the breadcrumb trail in a straight line behind the locomotive. */
	private void fillTrail(Vec3 start, Direction dir) {
		float yaw = dir.toYRot();
		for (int i = 0; i < 140; i++) {
			trail.add(new double[] { start.x - dir.getStepX() * i * 0.25, start.y, start.z - dir.getStepZ() * i * 0.25, yaw });
		}
		lastSample = trail.get(0).clone();
		java.util.Arrays.fill(lastYaw, yaw);
	}

	static Train spawn(ServerLevel level, BlockPos cell, Direction dir, boolean delivery) {
		Train tr = new Train(cell);
		tr.delivery = delivery;
		tr.heading = dir;
		Vec3 c = center(cell);
		float yaw = dir.toYRot();
		tr.fillTrail(c, dir);
		double[] c1 = tr.trail.get(TRAIL_STEP_POINTS), c2 = tr.trail.get(TRAIL_STEP_POINTS * 2);

		Util.persistent = !delivery;
		try {
			Util.summon(level, "minecraft:armor_stand", c.x, c.y, c.z, tr.loco, stand(locoParts(yaw)));
			Util.summon(level, "minecraft:armor_stand", c1[0], c1[1], c1[2], tr.cargoCar, stand(cargoParts(yaw)));
			Util.summon(level, "minecraft:armor_stand", c2[0], c2[1], c2[2], tr.coach, stand(coachParts(yaw)));
			if (delivery) tr.spawnGuard(level, c2[0], c2[1] + 0.45, c2[2]);
		} finally {
			Util.persistent = false;
		}
		if (delivery) {
			tr.cargo = generateCargo(level.getRandom());
			tr.nextRaid = 20 * 150 + level.getRandom().nextInt(20 * 150);
		} else {
			tr.fuel = COAL;
			tr.dwell = 0;
		}
		return tr;
	}

	/** Re-creates a saved player train; its entities already exist in the world. */
	static Train restore(UUID loco, UUID cargoCar, UUID coach, BlockPos cell, Direction dir, int fuel, boolean auto) {
		Train tr = new Train(cell);
		tr.delivery = false;
		tr.loco = loco;
		tr.cargoCar = cargoCar;
		tr.coach = coach;
		tr.heading = dir;
		tr.fuel = fuel;
		tr.auto = auto;
		tr.fillTrail(center(cell), dir);
		return tr;
	}

	private static String stand(String parts) {
		return "Invisible:1b,NoGravity:1b,Invulnerable:1b,Small:1b,Silent:1b,DisabledSlots:4144959,Passengers:[" + parts + "]";
	}

	private void spawnGuard(ServerLevel level, double x, double y, double z) {
		guard = UUID.randomUUID();
		Util.summon(level, "minecraft:iron_golem", x, y, z, guard,
				"PlayerCreated:1b,PersistenceRequired:1b,CustomName:\"Train Guard\",CustomNameVisible:1b,"
						+ "Health:140f,attributes:[{id:\"minecraft:max_health\",base:140d}]");
	}

	// Models: forward is +Z at yaw 0; all coordinates are relative to the rail top.
	private static String locoParts(float yaw) {
		return String.join(",",
				Util.box("black_concrete", 0, 0.225, 0, 1.6, 0.25, 3.4, yaw),
				Util.box("gray_concrete", 0, 0.95, 0.7, 1.1, 1.0, 1.9, yaw),
				Util.box("black_concrete", 0, 1.75, 1.35, 0.35, 0.7, 0.35, yaw),
				Util.box("gray_concrete", 0, 2.15, 1.35, 0.55, 0.12, 0.55, yaw),
				Util.box("glowstone", 0, 0.95, 1.66, 0.4, 0.4, 0.05, yaw),
				Util.box("dark_oak_planks", -0.75, 1.05, -0.98, 0.1, 1.4, 1.45, yaw),
				Util.box("dark_oak_planks", 0.75, 1.05, -0.98, 0.1, 1.4, 1.45, yaw),
				Util.box("dark_oak_planks", 0, 1.05, -1.65, 1.4, 1.4, 0.1, yaw),
				Util.box("spruce_planks", 0, 2.4, -0.98, 1.7, 0.12, 1.65, yaw),
				wheels(yaw));
	}

	private static String cargoParts(float yaw) {
		return String.join(",",
				Util.box("gray_concrete", 0, 0.225, 0, 1.6, 0.25, 3.6, yaw),
				Util.box("red_terracotta", 0, 0.95, 0, 1.5, 1.2, 3.2, yaw),
				Util.box("dark_oak_planks", 0, 1.62, 0, 1.6, 0.12, 3.3, yaw),
				Util.box("gold_block", 0.76, 1.0, 0, 0.04, 0.5, 1.0, yaw),
				Util.box("gold_block", -0.76, 1.0, 0, 0.04, 0.5, 1.0, yaw),
				wheels(yaw));
	}

	private static String coachParts(float yaw) {
		return String.join(",",
				Util.box("gray_concrete", 0, 0.225, 0, 1.6, 0.25, 3.6, yaw),
				Util.box("oak_planks", 0, 0.4, 0, 1.5, 0.1, 3.4, yaw),
				Util.box("stripped_oak_log", 0.7, 0.85, 1.6, 0.1, 0.8, 0.1, yaw),
				Util.box("stripped_oak_log", -0.7, 0.85, 1.6, 0.1, 0.8, 0.1, yaw),
				Util.box("stripped_oak_log", 0.7, 0.85, -1.6, 0.1, 0.8, 0.1, yaw),
				Util.box("stripped_oak_log", -0.7, 0.85, -1.6, 0.1, 0.8, 0.1, yaw),
				Util.box("oak_planks", 0.7, 1.2, 0, 0.06, 0.06, 3.2, yaw),
				Util.box("oak_planks", -0.7, 1.2, 0, 0.06, 0.06, 3.2, yaw),
				Util.box("spruce_planks", 0, 0.6, -1.2, 1.2, 0.2, 0.4, yaw),
				wheels(yaw));
	}

	private static String wheels(float yaw) {
		List<String> w = new ArrayList<>();
		for (double sx : new double[] { -0.85, 0.85 }) {
			for (double sz : new double[] { -1.0, 1.0 }) {
				w.add(Util.box("iron_block", sx, 0.2, sz, 0.12, 0.4, 0.4, yaw));
			}
		}
		return String.join(",", w);
	}

	static List<ItemStack> generateCargo(RandomSource r) {
		List<ItemStack> c = new ArrayList<>();
		c.add(new ItemStack(Items.EMERALD, 6 + r.nextInt(9)));
		c.add(new ItemStack(Items.IRON_INGOT, 8 + r.nextInt(13)));
		c.add(new ItemStack(Items.GOLD_INGOT, 4 + r.nextInt(7)));
		c.add(new ItemStack(Items.BREAD, 6 + r.nextInt(7)));
		c.add(new ItemStack(Items.PAPER, 8 + r.nextInt(9)));
		if (r.nextInt(2) == 0) c.add(new ItemStack(Items.DIAMOND, 1 + r.nextInt(2)));
		if (r.nextInt(3) == 0) c.add(new ItemStack(Items.EMERALD_BLOCK, 1));
		return c;
	}

	// ---------------------------------------------------------------- queries

	boolean isPart(UUID id) {
		return id.equals(loco) || id.equals(cargoCar) || id.equals(coach);
	}

	List<ServerPlayer> riders(ServerLevel level) {
		List<ServerPlayer> out = new ArrayList<>();
		for (UUID id : new UUID[] { loco, cargoCar, coach }) {
			Entity e = Util.get(level, id);
			if (e == null) continue;
			for (Entity p : e.getPassengers()) if (p instanceof ServerPlayer sp) out.add(sp);
		}
		return out;
	}

	static Vec3 center(BlockPos p) {
		return new Vec3(p.getX() + 0.5, p.getY() + 0.125, p.getZ() + 0.5);
	}

	private static boolean isTrack(ServerLevel level, BlockPos p) {
		return level.hasChunkAt(p) && level.getBlockState(p).is(IronHorse.TRAIN_TRACK);
	}

	/** Chooses the next track cell. steer: -1 prefers left, +1 prefers right, 0 straight-first. */
	static Step pick(ServerLevel level, BlockPos at, Direction h, int steer) {
		Direction r = h.getClockWise(), l = h.getCounterClockWise();
		Direction[] order = steer < 0 ? new Direction[] { l, h, r } : steer > 0 ? new Direction[] { r, h, l } : new Direction[] { h, r, l };
		for (Direction d : order) {
			for (int dy : new int[] { 0, 1, -1 }) {
				BlockPos p = at.relative(d).offset(0, dy, 0);
				if (isTrack(level, p)) return new Step(p, d);
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- tick

	void tick(ServerLevel level) {
		age++;
		Entity l = Util.get(level, loco), c1 = Util.get(level, cargoCar), c2 = Util.get(level, coach);
		if (l == null || c1 == null || c2 == null) {
			if (level.hasChunkAt(to) && ++missing > 40) dead = true;
			return;
		}
		missing = 0;

		// ---- who is driving?
		ServerPlayer driver = null;
		for (Entity p : l.getPassengers()) if (p instanceof ServerPlayer sp) { driver = sp; break; }
		driven = driver != null;
		steer = 0;
		Input in = driven ? driver.getLastClientInput() : null;
		if (in != null) steer = in.left() ? -1 : in.right() ? 1 : 0;

		// ---- speed control
		boolean ambushed = raidBlocksTrack(level, l);
		if (fuel <= 0) {
			speed = Math.max(0, speed - 0.01);
		} else if (driven) {
			if (in == null) speed = Math.max(0, speed - 0.004);
			else if (in.forward()) speed = Math.min(MAX, speed + ACCEL);
			else if (in.backward()) speed = Math.max(0, speed - BRAKE);
			else speed = Math.max(0, speed - 0.004);
		} else if (!delivery && !auto) {
			speed = Math.max(0, speed - 0.02);
		} else {
			double target = CRUISE;
			if (dwell > 0) { dwell--; target = 0; }
			else if (ambushed) target = 0;
			else if (hasLeft && manhattan(from, station) < 6) target = 0.07;
			if (speed < target) speed = Math.min(target, speed + ACCEL);
			else speed = Math.max(target, speed - BRAKE);
		}

		// ---- fuel
		if (speed > 0.01) fuel -= speed > 0.35 ? 2 : 1;
		else if (fuel > 0 && age % 20 == 0) fuel -= 1;
		if (fuel < 0) fuel = 0;
		if (fuel == 600 || fuel == 120) {
			for (ServerPlayer p : riders(level)) p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
					"§e[Iron Horse] §fBoiler pressure is low - shovel in some coal!"));
		}

		// ---- movement along the track grid
		if (speed > 0.001) {
			if (to.equals(from)) {
				Step s = pick(level, from, heading, steer);
				if (s == null) speed = 0; else { to = s.pos(); heading = s.dir(); t = 0; }
			}
			if (!to.equals(from)) {
				t += speed;
				while (t >= 1.0) {
					t -= 1.0;
					from = to;
					arrive(level);
					if (speed <= 0.0) { t = 0; break; }
					Step s = pick(level, from, heading, steer);
					if (s == null) { speed = 0; t = 0; break; }
					to = s.pos();
					heading = s.dir();
				}
			}
		}

		Vec3 a = center(from), b = center(to);
		double k = to.equals(from) ? 0 : t;
		Vec3 pos = new Vec3(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k, a.z + (b.z - a.z) * k);
		float yaw = heading.toYRot();

		// ---- breadcrumb trail (fixed 0.25 spacing so cars keep their distance at any speed)
		double[] ls = lastSample;
		while (true) {
			double dx = pos.x - ls[0], dy = pos.y - ls[1], dz = pos.z - ls[2];
			double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (d < 0.25) break;
			double f = 0.25 / d;
			ls = new double[] { ls[0] + dx * f, ls[1] + dy * f, ls[2] + dz * f, yaw };
			trail.add(0, ls);
			if (trail.size() > 140) trail.remove(trail.size() - 1);
		}
		lastSample = ls;

		place(l, 0, pos.x, pos.y, pos.z, yaw);
		double[] p1 = trail.get(Math.min(TRAIL_STEP_POINTS, trail.size() - 1));
		double[] p2 = trail.get(Math.min(TRAIL_STEP_POINTS * 2, trail.size() - 1));
		place(c1, 1, p1[0], p1[1], p1[2], (float) p1[3]);
		place(c2, 2, p2[0], p2[1], p2[2], (float) p2[3]);

		smoke(level, pos);
		if (delivery) {
			tickGuard(level, c2, p2);
			tickRaid(level, pos, new Vec3(p1[0], p1[1], p1[2]));
		}
		if (grudgeTicks > 0) grudgeTicks--;
	}

	private static int manhattan(BlockPos a, BlockPos b) {
		return Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
	}

	private void place(Entity stand, int idx, double x, double y, double z, float yaw) {
		stand.setPos(x, y, z);
		if (Math.abs(lastYaw[idx] - yaw) > 0.5f) {
			lastYaw[idx] = yaw;
			stand.setYRot(yaw);
			for (Entity p : stand.getPassengers()) {
				if (p.getTags().contains("ihv")) p.setYRot(yaw);
			}
		}
	}

	private boolean markerNear(ServerLevel level) {
		for (Direction d : Direction.Plane.HORIZONTAL) {
			BlockPos n = from.relative(d);
			if (level.getBlockState(n).is(IronHorse.TRAIN_STATION) || level.getBlockState(n.above()).is(IronHorse.TRAIN_STATION)) return true;
		}
		return level.getBlockState(from.above()).is(IronHorse.TRAIN_STATION);
	}

	private void arrive(ServerLevel level) {
		if (!delivery) {
			// player trains stop at any Station Marker next to the track
			if (markerNear(level)) {
				Util.sound(level, "block.bell.use", center(from), 2.0f, 1.2f);
				if (!driven) { speed = 0; t = 0; dwell = 200; }
			}
			return;
		}
		if (!hasLeft && manhattan(from, station) > 8) hasLeft = true;
		if (hasLeft && from.equals(station)) {
			hasLeft = false;
			if (!driven) { speed = 0; t = 0; dwell = DWELL; }
			onStation(level);
		}
	}

	// ---------------------------------------------------------------- station / deliveries

	private void onStation(ServerLevel level) {
		laps++;
		Vec3 at = center(station);
		Util.sound(level, "block.bell.use", at, 3.0f, 1.0f);
		RandomSource r = level.getRandom();
		List<ServerPlayer> riders = riders(level);
		if (!cargo.isEmpty()) {
			StringBuilder sb = new StringBuilder();
			for (ItemStack s : cargo) sb.append(s.getCount()).append("x ").append(s.getHoverName().getString()).append(", ");
			String list = sb.substring(0, sb.length() - 2);
			Util.tellNear(level, at, 64, "§6[Station Master] §fShipment delivered: " + list + ". The villagers thank you!");
			Util.sound(level, "entity.villager.celebrate", at, 1.5f, 1.0f);
			for (ServerPlayer p : riders) {
				reward(p, 3 + r.nextInt(4), 20);
				p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
						"§a[Iron Horse] §fDelivery bonus for riding along!"));
			}
		} else {
			Util.tellNear(level, at, 64, "§c[Station Master] §fThe shipment never arrived... the villagers are going hungry.");
			Util.sound(level, "entity.villager.no", at, 1.5f, 1.0f);
		}
		cargo = generateCargo(r);
		if (fuel < DEPOT_MIN) {
			fuel = DEPOT_MIN;
			Util.tellNear(level, at, 64, "§7[Depot] The boiler was topped up with coal.");
		}
		if (Util.get(level, guard) == null) {
			double[] p = trail.get(Math.min(TRAIL_STEP_POINTS * 2, trail.size() - 1));
			spawnGuard(level, p[0], p[1] + 0.45, p[2]);
			Util.tellNear(level, at, 64, "§7[Depot] A new Train Guard has been hired.");
		}
	}

	static void reward(ServerPlayer p, int emeralds, int xp) {
		ItemStack s = new ItemStack(Items.EMERALD, emeralds);
		if (!p.getInventory().add(s)) p.drop(s, false);
		p.giveExperiencePoints(xp);
	}

	// ---------------------------------------------------------------- smoke

	private void smoke(ServerLevel level, Vec3 pos) {
		if (fuel <= 0) return;
		boolean moving = speed > 0.02;
		if (!moving && age % 20 != 0) return;
		if (moving && age % 2 != 0) return;
		double fx = heading.getStepX(), fz = heading.getStepZ();
		double x = pos.x + fx * 1.35, y = pos.y + 2.35, z = pos.z + fz * 1.35;
		// count = 0 => the offsets are used as the particle's velocity
		level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, x, y, z, 0, -fx * 0.03, 0.08, -fz * 0.03, 1.0);
		if (moving && age % 4 == 0) {
			level.sendParticles(ParticleTypes.LARGE_SMOKE, x, y + 0.1, z, 0, -fx * 0.05, 0.05, -fz * 0.05, 1.0);
		}
	}

	// ---------------------------------------------------------------- guard

	private void tickGuard(ServerLevel level, Entity coachStand, double[] coachPos) {
		Entity g = Util.get(level, guard);
		if (!(g instanceof Mob gm) || !gm.isAlive()) return;

		if (age % 20 == 0) {
			LivingEntity best = null;
			double bd = 30 * 30;
			if (raid != null) {
				for (UUID id : raid.raiders) {
					Entity e = Util.get(level, id);
					if (e instanceof LivingEntity le && le.isAlive()) {
						double d = le.distanceToSqr(gm);
						if (d < bd) { bd = d; best = le; }
					}
				}
			}
			if (grudgeTicks > 0 && grudge != null) {
				ServerPlayer gp = level.getServer().getPlayerList().getPlayer(grudge);
				if (gp != null && gp.isAlive() && !gp.isCreative() && gp.distanceToSqr(gm) < 40 * 40) best = gp;
			}
			if (best != null) gm.setTarget(best);
		}

		LivingEntity target = gm.getTarget();
		boolean fighting = target != null && target.isAlive();
		double cx = coachPos[0], cy = coachPos[1] + 0.45, cz = coachPos[2];
		double dist = gm.distanceToSqr(cx, cy, cz);
		if (!fighting || dist > 24 * 24) {
			if (dist > 24 * 24) gm.setTarget(null);
			gm.setNoGravity(true);
			gm.setPos(cx, cy, cz);
			gm.setDeltaMovement(Vec3.ZERO);
			gm.setYRot(heading.toYRot());
		} else {
			gm.setNoGravity(false);
		}
	}

	// ---------------------------------------------------------------- raids

	/** While raiders stand near the locomotive, the autopilot train halts (it is being ambushed). */
	private boolean raidBlocksTrack(ServerLevel level, Entity loco) {
		if (raid == null || raid.thief != null) return false;
		for (UUID id : raid.raiders) {
			Entity e = Util.get(level, id);
			if (e != null && e.isAlive() && e.distanceToSqr(loco) < 14 * 14) return true;
		}
		return false;
	}

	private void tickRaid(ServerLevel level, Vec3 locoPos, Vec3 cargoPos) {
		if (raid == null) {
			if (!driven && speed < 0.05) return; // only ambush a moving train
			if (--nextRaid > 0) return;
			boolean witness = false;
			for (ServerPlayer p : level.players()) {
				if (p.distanceToSqr(locoPos.x, locoPos.y, locoPos.z) < 160 * 160) { witness = true; break; }
			}
			if (witness) startRaid(level);
			else nextRaid = 600;
			return;
		}
		raid.age++;
		if (raid.age % 10 != 0) return;

		int alive = 0;
		Mob nearCargo = null;
		for (UUID id : raid.raiders) {
			Entity e = Util.get(level, id);
			if (e instanceof Mob m && m.isAlive()) {
				alive++;
				if (id.equals(raid.thief)) raid.thiefPos = m.position();
				if (m.distanceToSqr(cargoPos.x, cargoPos.y, cargoPos.z) < 5 * 5) nearCargo = m;
				if (raid.age % 20 == 0) orders(m, id, locoPos, cargoPos);
			}
		}

		// A thief that carries the loot: drop it where the thief falls.
		if (raid.thief != null && raid.loot != null) {
			Entity te = Util.get(level, raid.thief);
			if (te == null || !te.isAlive()) {
				Vec3 at = raid.thiefPos != null ? raid.thiefPos : cargoPos;
				for (ItemStack s : raid.loot) level.addFreshEntity(new ItemEntity(level, at.x, at.y + 0.5, at.z, s));
				raid.loot = null;
				Util.tellNear(level, at, 64, "§a[Iron Horse] §fThe thief is down - the stolen cargo is yours to keep!");
			} else {
				raid.escapeTimer += 10;
			}
		}

		// Robbery: raiders that reach the cargo car and stay there.
		if (raid.thief == null && nearCargo != null && !cargo.isEmpty()) raid.robProgress += 10;
		else raid.robProgress = Math.max(0, raid.robProgress - 5);
		if (raid.thief == null && raid.robProgress >= 60 && nearCargo != null) {
			raid.thief = nearCargo.getUUID();
			raid.loot = cargo;
			raid.thiefPos = nearCargo.position();
			cargo = new ArrayList<>();
			nearCargo.addEffect(new MobEffectInstance(MobEffects.GLOWING, 2400, 0, false, false));
			Util.tellNear(level, cargoPos, 96, "§c[Iron Horse] §fThe cargo has been ROBBED! Hunt down the glowing thief!");
			Util.sound(level, "entity.pillager.celebrate", cargoPos, 2.0f, 1.0f);
		}

		if (alive == 0) {
			endRaid(level, cargoPos, true);
		} else if (raid.escapeTimer >= 1800 || raid.age > 7200) {
			for (UUID id : raid.raiders) Util.discardAll(Util.get(level, id));
			Util.tellNear(level, cargoPos, 96, "§c[Iron Horse] §fThe raiders escaped into the wilderness with the loot.");
			endRaid(level, cargoPos, false);
		}
	}

	private void orders(Mob m, UUID id, Vec3 locoPos, Vec3 cargoPos) {
		if (id.equals(raid.thief)) {
			// run away from the train
			Vec3 away = m.position().subtract(cargoPos).multiply(1, 0, 1);
			if (away.lengthSqr() < 1e-4) away = new Vec3(1, 0, 0);
			away = away.normalize().scale(40);
			m.getNavigation().moveTo(m.getX() + away.x, m.getY(), m.getZ() + away.z, 1.2);
		} else if (m.getTarget() == null) {
			m.getNavigation().moveTo(cargoPos.x, cargoPos.y, cargoPos.z, 1.0);
		}
	}

	private void endRaid(ServerLevel level, Vec3 at, boolean cleared) {
		if (cleared) {
			RandomSource r = level.getRandom();
			boolean any = false;
			for (ServerPlayer p : level.players()) {
				if (p.distanceToSqr(at.x, at.y, at.z) < 48 * 48 && !p.isSpectator()) {
					reward(p, 8 + r.nextInt(9), 60);
					p.addEffect(new MobEffectInstance(MobEffects.HERO_OF_THE_VILLAGE, 6000, 0));
					p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
							"§a[Iron Horse] §fRaiders defeated! The villagers reward your bravery."));
					any = true;
				}
			}
			if (!any) Util.tellNear(level, at, 96, "§7[Iron Horse] The guard drove off the raiders.");
		}
		raid = null;
		nextRaid = 20 * 180 + level.getRandom().nextInt(20 * 240);
	}

	/** Spawns an ambush on the track about 26 cells ahead of the train. */
	void startRaid(ServerLevel level) {
		BlockPos c = to;
		Direction h = heading;
		for (int i = 0; i < 26; i++) {
			Step s = pick(level, c, h, 0);
			if (s == null) break;
			c = s.pos();
			h = s.dir();
		}
		double x = c.getX() + 0.5, y = c.getY() + 0.2, z = c.getZ() + 0.5;
		raid = new Raid();
		String[] types = { "minecraft:pillager", "minecraft:pillager", "minecraft:pillager", "minecraft:vindicator", "minecraft:vindicator" };
		for (int i = 0; i < types.length; i++) {
			UUID id = UUID.randomUUID();
			raid.raiders.add(id);
			String gear = types[i].endsWith("pillager")
					? "equipment:{mainhand:{id:\"minecraft:crossbow\"}}"
					: "equipment:{mainhand:{id:\"minecraft:iron_axe\"}}";
			double ox = (i % 3 - 1) * 1.1, oz = (i / 3) * 1.1;
			Util.summon(level, types[i], x + ox, y, z + oz, id, "PersistenceRequired:1b," + gear);
		}
		Vec3 at = new Vec3(x, y, z);
		Util.tellNear(level, at, 160, "§c[Iron Horse] §fPillagers are ambushing the delivery train! Defend it!");
		Util.sound(level, "item.goat_horn.sound.0", at, 4.0f, 1.0f);
		dwell = 0;
	}

	// ---------------------------------------------------------------- interaction

	/** @return true if the interaction was handled. */
	boolean interact(ServerPlayer p, Entity e, InteractionHand hand) {
		UUID id = e.getUUID();
		if (!isPart(id)) return false;
		if (hand != InteractionHand.MAIN_HAND) return true;
		ServerLevel level = (ServerLevel) p.level();
		ItemStack held = p.getItemInHand(hand);
		var msg = (java.util.function.Consumer<String>) s -> p.sendSystemMessage(net.minecraft.network.chat.Component.literal(s));

		if (id.equals(loco)) {
			boolean coal = held.is(Items.COAL) || held.is(Items.CHARCOAL);
			boolean block = held.is(Items.COAL_BLOCK);
			if (coal || block) {
				if (fuel >= FUEL_MAX - 100) { msg.accept("§e[Iron Horse] §fThe boiler is full."); return true; }
				fuel = Math.min(FUEL_MAX, fuel + (block ? COAL * 9 : COAL));
				if (!p.isCreative()) held.shrink(1);
				msg.accept("§a[Iron Horse] §fCoal loaded. Boiler: " + (fuel * 100 / FUEL_MAX) + "%");
				return true;
			}
			if (p.isShiftKeyDown()) {
				if (!delivery) auto = !auto;
				msg.accept("§6[Iron Horse] §fBoiler " + (fuel * 100 / FUEL_MAX) + "% | "
						+ (delivery ? "laps " + laps + " | " : "")
						+ (driven ? "driven" : (delivery || auto) ? "autopilot ON" : "autopilot OFF (parked)")
						+ " | hold coal and right-click to refuel" + (delivery ? "" : " | sneak + right-click toggles autopilot"));
				return true;
			}
			for (Entity r : e.getPassengers()) {
				if (r instanceof ServerPlayer) { msg.accept("§e[Iron Horse] §fSomeone is already driving."); return true; }
			}
			p.startRiding(e, true);
			msg.accept("§6[Iron Horse] §fYou are the driver. W = throttle, S = brake, A/D = pick a junction branch, Shift = get off. Letting go of the cab hands control back to autopilot.");
			return true;
		}
		if (id.equals(coach)) {
			p.startRiding(e, true);
			msg.accept("§6[Iron Horse] §fYou are riding along. Complete the lap and the station pays you.");
			return true;
		}
		// cargo car
		if (!delivery) {
			if (p.isShiftKeyDown()) {
				TrainManager.dismantle(this, p);
			} else {
				p.startRiding(e, true);
				msg.accept("§6[Iron Horse] §fYou are riding along. Sneak + right-click this car to pick the train back up.");
			}
			return true;
		}
		if (p.isShiftKeyDown()) {
			if (cargo.isEmpty()) { msg.accept("§7The cargo hold is empty."); return true; }
			for (ItemStack s : cargo) {
				if (!p.getInventory().add(s)) p.drop(s, false);
			}
			cargo = new ArrayList<>();
			grudge = p.getUUID();
			grudgeTicks = 1200;
			msg.accept("§c[Iron Horse] §fYou robbed the train! The guard is coming for you...");
			Util.sound(level, "entity.iron_golem.attack", e.position(), 2.0f, 0.8f);
		} else {
			StringBuilder sb = new StringBuilder();
			for (ItemStack s : cargo) sb.append(s.getCount()).append("x ").append(s.getHoverName().getString()).append(", ");
			msg.accept("§6[Iron Horse] §fCargo: " + (cargo.isEmpty() ? "empty" : sb.substring(0, sb.length() - 2))
					+ "  §7(sneak + right-click to rob it)");
		}
		return true;
	}

	// ---------------------------------------------------------------- persistence

	String serialize() {
		return loco + "," + cargoCar + "," + coach + "," + from.getX() + "," + from.getY() + "," + from.getZ()
				+ "," + heading.getName() + "," + fuel + "," + (auto ? 1 : 0);
	}

	// ---------------------------------------------------------------- cleanup

	void cleanup(ServerLevel level) {
		Util.discardAll(Util.get(level, loco));
		Util.discardAll(Util.get(level, cargoCar));
		Util.discardAll(Util.get(level, coach));
		Util.discardAll(Util.get(level, guard));
		if (raid != null) for (UUID id : raid.raiders) Util.discardAll(Util.get(level, id));
	}
}
