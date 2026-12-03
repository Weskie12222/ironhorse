package com.ironhorse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import com.mojang.brigadier.Command;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

/** Session-level orchestration: delivery loop + train, player trains (saved to disk), interactions, commands. */
final class TrainManager {
	private static Train train;                      // the world's delivery train
	private static final List<Train> players = new ArrayList<>();
	private static boolean started;
	private static int[] site; // cx, y, cz
	private static int cooldown = 40;
	private static int saveTimer;
	private static final List<Entity> pendingDiscard = new ArrayList<>();

	private TrainManager() {}

	static void init() {
		// Delivery-train parts from an earlier session are stale (its state lives in memory): remove them.
		// Player trains use the permanent "ihp" tag and are restored from ironhorse_trains.txt instead.
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			var tags = entity.getTags();
			if (tags.contains("ih") && !tags.contains(Util.SESSION)) pendingDiscard.add(entity);
		});

		ServerTickEvents.END_SERVER_TICK.register(TrainManager::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(TrainManager::save);

		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (!(player instanceof ServerPlayer sp) || !(level instanceof ServerLevel)) return InteractionResult.PASS;
			if (train != null && train.interact(sp, entity, hand)) return InteractionResult.SUCCESS;
			for (Train t : new ArrayList<>(players)) {
				if (t.interact(sp, entity, hand)) return InteractionResult.SUCCESS;
			}
			return InteractionResult.PASS;
		});

		// /ironhorse locate -> where the delivery train, its station and player trains are
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
				dispatcher.register(Commands.literal("ironhorse")
						.then(Commands.literal("locate").executes(ctx -> {
							ServerLevel ow = ctx.getSource().getServer().overworld();
							List<String> lines = new ArrayList<>();
							if (site == null) {
								lines.add("Iron Horse: the loop is not built yet - try again in a moment.");
							} else {
								Entity loco = train == null ? null : Util.get(ow, train.loco);
								String st = String.format("station at %d %d %d", site[0], site[1], site[2] + WorldBuilder.R);
								lines.add(loco != null
										? String.format("Delivery train at %d %d %d | %s", (int) loco.getX(), (int) loco.getY(), (int) loco.getZ(), st)
										: "Delivery train is respawning | " + st);
							}
							int n = 1;
							for (Train t : players) {
								Entity l = Util.get(ow, t.loco);
								lines.add(l != null
										? String.format("Your train #%d at %d %d %d", n, (int) l.getX(), (int) l.getY(), (int) l.getZ())
										: String.format("Your train #%d near %d %d %d (chunk not loaded)", n, t.from.getX(), t.from.getY(), t.from.getZ()));
								n++;
							}
							for (String line : lines) ctx.getSource().sendSuccess(() -> Component.literal(line), false);
							return Command.SINGLE_SUCCESS;
						}))));
	}

	private static void tick(MinecraftServer server) {
		if (!pendingDiscard.isEmpty()) {
			for (Entity e : pendingDiscard) e.discard();
			pendingDiscard.clear();
		}
		ServerLevel level = server.overworld();
		if (level == null) return;

		if (!started) {
			started = true;
			setup(server, level);
			loadTrains(server);
		}

		if (site != null) {
			if (train != null) {
				train.tick(level);
				if (train.dead) {
					IronHorse.LOGGER.info("Delivery train was destroyed - respawning at the station.");
					train.cleanup(level);
					train = null;
					cooldown = 200;
				}
			} else if (--cooldown <= 0) {
				train = Train.spawn(level, new BlockPos(site[0], site[1], site[2] + WorldBuilder.R));
			}
		}

		boolean changed = false;
		for (Iterator<Train> it = players.iterator(); it.hasNext();) {
			Train t = it.next();
			t.tick(level);
			if (t.dead) {
				t.cleanup(level);
				it.remove();
				changed = true;
			}
		}
		if (changed || ++saveTimer >= 100) {
			saveTimer = 0;
			save(server);
		}
	}

	// ------------------------------------------------------------ player trains

	static void place(ServerLevel level, BlockPos cell, Direction facing) {
		// face along the track if the clicked direction has none
		Direction dir = facing;
		Train.Step s = Train.pick(level, cell, facing, 0);
		if (s != null) dir = s.dir();
		else {
			for (Direction d : Direction.Plane.HORIZONTAL) {
				if (level.getBlockState(cell.relative(d)).is(IronHorse.TRAIN_TRACK)) { dir = d; break; }
			}
		}
		players.add(Train.spawn(level, cell, dir, false));
		save(level.getServer());
	}

	static void dismantle(Train t, ServerPlayer p) {
		ServerLevel level = (ServerLevel) p.level();
		t.cleanup(level);
		players.remove(t);
		ItemStack kit = new ItemStack(IronHorse.TRAIN_KIT);
		if (!p.getInventory().add(kit)) p.drop(kit, false);
		p.sendSystemMessage(Component.literal("§a[Iron Horse] §fTrain packed back into a kit."));
		save(level.getServer());
	}

	private static Path trainsFile(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("ironhorse_trains.txt");
	}

	private static void save(MinecraftServer server) {
		try {
			StringBuilder sb = new StringBuilder();
			for (Train t : players) sb.append(t.serialize()).append('\n');
			Files.writeString(trainsFile(server), sb.toString());
		} catch (IOException ex) {
			IronHorse.LOGGER.error("Could not save player trains", ex);
		}
	}

	private static void loadTrains(MinecraftServer server) {
		Path f = trainsFile(server);
		if (!Files.exists(f)) return;
		try {
			for (String line : Files.readAllLines(f)) {
				if (line.isBlank()) continue;
				String[] p = line.trim().split(",");
				Direction d = Direction.byName(p[6]);
				players.add(Train.restore(UUID.fromString(p[0]), UUID.fromString(p[1]), UUID.fromString(p[2]),
						new BlockPos(Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5])),
						d == null ? Direction.NORTH : d, Integer.parseInt(p[7]), p[8].equals("1")));
			}
		} catch (IOException | RuntimeException ex) {
			IronHorse.LOGGER.error("Could not load player trains", ex);
		}
	}

	// ------------------------------------------------------------ world setup

	private static void setup(MinecraftServer server, ServerLevel level) {
		Path file = server.getWorldPath(LevelResource.ROOT).resolve("ironhorse_site.txt");
		try {
			if (Files.exists(file)) {
				String[] p = Files.readString(file).trim().split(",");
				site = new int[] { Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]) };
			} else {
				site = WorldBuilder.findSite(level);
				WorldBuilder.build(level, site[0], site[1], site[2]);
				Files.writeString(file, site[0] + "," + site[1] + "," + site[2]);
				IronHorse.LOGGER.info("Built the delivery loop at {} {} {}", site[0], site[1], site[2]);
			}
		} catch (IOException | RuntimeException ex) {
			IronHorse.LOGGER.error("Iron Horse could not set up the world", ex);
			site = null;
			return;
		}
		WorldBuilder.forceLoad(level, site[0], site[2]);

		Util.summon(level, "minecraft:villager", site[0] + 4.5, site[1] + 0.5, site[2] + WorldBuilder.R + 2.5, UUID.randomUUID(),
				"NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Rotation:[180f,0f],CustomName:\"Station Master\","
						+ "CustomNameVisible:1b,VillagerData:{profession:\"minecraft:cartographer\",level:2,type:\"minecraft:plains\"}");
	}
}
