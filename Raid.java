package com.ironhorse;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** One pillager ambush against the delivery train. */
final class Raid {
	final List<UUID> raiders = new ArrayList<>();
	int age;
	int robProgress;
	UUID thief;
	List<ItemStack> loot;
	Vec3 thiefPos;
	int escapeTimer;
}
