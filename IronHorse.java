package com.ironhorse;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Iron Horse: coal-powered delivery trains, pillager ambushes and a train guard. */
public class IronHorse implements ModInitializer {
	public static final String MOD_ID = "ironhorse";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static Block TRAIN_TRACK;
	public static Item TRAIN_TRACK_ITEM;
	public static Block TRAIN_STATION;
	public static Item TRAIN_STATION_ITEM;
	public static Item TRAIN_KIT;

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitialize() {
		ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id("train_track"));
		TRAIN_TRACK = Registry.register(BuiltInRegistries.BLOCK, blockKey,
				new TrainTrackBlock(BlockBehaviour.Properties.of()
						.strength(1.5f, 6.0f)
						.sound(SoundType.METAL)
						.noOcclusion()
						.setId(blockKey)));

		ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id("train_track"));
		TRAIN_TRACK_ITEM = Registry.register(BuiltInRegistries.ITEM, itemKey,
				new BlockItem(TRAIN_TRACK, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));

		ResourceKey<Block> stationKey = ResourceKey.create(Registries.BLOCK, id("train_station"));
		TRAIN_STATION = Registry.register(BuiltInRegistries.BLOCK, stationKey,
				new Block(BlockBehaviour.Properties.of().strength(2.0f, 6.0f).sound(SoundType.METAL).setId(stationKey)));
		ResourceKey<Item> stationItemKey = ResourceKey.create(Registries.ITEM, id("train_station"));
		TRAIN_STATION_ITEM = Registry.register(BuiltInRegistries.ITEM, stationItemKey,
				new BlockItem(TRAIN_STATION, new Item.Properties().setId(stationItemKey).useBlockDescriptionPrefix()));

		ResourceKey<Item> kitKey = ResourceKey.create(Registries.ITEM, id("train_kit"));
		TRAIN_KIT = Registry.register(BuiltInRegistries.ITEM, kitKey,
				new TrainKitItem(new Item.Properties().setId(kitKey).stacksTo(1)));

		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(tab -> {
			tab.accept(TRAIN_TRACK_ITEM);
			tab.accept(TRAIN_STATION_ITEM);
			tab.accept(TRAIN_KIT);
		});

		TrainManager.init();
		LOGGER.info("Iron Horse loaded - all aboard!");
	}
}
