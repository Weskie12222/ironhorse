package com.ironhorse;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/** Right-click a Train Track with this to place your own train (locomotive, cargo car and coach). */
public class TrainKitItem extends Item {
	public TrainKitItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult useOn(UseOnContext ctx) {
		Level level = ctx.getLevel();
		if (!(level instanceof ServerLevel sl)) return InteractionResult.SUCCESS;
		Player p = ctx.getPlayer();
		BlockPos pos = ctx.getClickedPos();
		if (!sl.getBlockState(pos).is(IronHorse.TRAIN_TRACK)) {
			if (p != null) p.sendSystemMessage(Component.literal("§e[Iron Horse] §fPlace the train kit on a Train Track."));
			return InteractionResult.FAIL;
		}
		if (sl.dimension() != Level.OVERWORLD) {
			if (p != null) p.sendSystemMessage(Component.literal("§e[Iron Horse] §fTrains only run in the Overworld (caves are fine!)."));
			return InteractionResult.FAIL;
		}
		TrainManager.place(sl, pos, ctx.getHorizontalDirection());
		if (p != null) {
			p.sendSystemMessage(Component.literal("§a[Iron Horse] §fTrain placed. Right-click the locomotive holding coal to fuel it."));
			if (!p.isCreative()) ctx.getItemInHand().shrink(1);
		}
		return InteractionResult.SUCCESS;
	}
}
