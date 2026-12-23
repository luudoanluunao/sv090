package com.example.skystrike;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.GameRules;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public class SkyStrike implements ModInitializer {
    private static final String TAG = "StrikeType";
    private static final long COOLDOWN_MS = 0;
    private final Map<UUID, Long> lastUse = new HashMap<>();

    public static GameRules.Key<GameRules.BooleanRule> BLOCK_DAMAGE;

    @Override
    public void onInitialize() {
        BLOCK_DAMAGE = GameRuleRegistry.register("skystrikeBlockDamage",
                GameRules.Category.MISC, GameRuleFactory.createBooleanRule(true));

        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
                dispatcher.register(literal("strike")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(literal("give")
                                .then(literal("nuke").executes(c -> give(c.getSource(), "nuke")))
                                .then(literal("stab").executes(c -> give(c.getSource(), "stab"))))
                        .then(aim("nuke"))
                        .then(aim("stab"))));

        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            // fishHook != null nghĩa là người chơi đang thu cần
            if (!(world instanceof ServerWorld serverWorld)
                    || !(player instanceof ServerPlayerEntity serverPlayer)
                    || !stack.isOf(Items.FISHING_ROD)
                    || stack.getNbt() == null
                    || !stack.getNbt().contains(TAG)
                    || player.fishHook == null
                    || !serverPlayer.hasPermissionLevel(2)) {
                return TypedActionResult.pass(stack);
            }

            long now = System.currentTimeMillis();
            long wait = COOLDOWN_MS - (now - lastUse.getOrDefault(player.getUuid(), 0L));
            if (wait > 0) {
                player.sendMessage(Text.literal("Chờ " + (wait / 1000 + 1) + " giây"), true);
            } else {
                net.minecraft.util.hit.HitResult hit = serverPlayer.raycast(1000, 1.0f, false);
                if (hit.getType() == net.minecraft.util.hit.HitResult.Type.MISS) {
                    player.sendMessage(Text.literal("Không thấy mục tiêu"), true);
                } else {
                    lastUse.put(player.getUuid(), now);
                    Strikes.fire(serverWorld, serverPlayer, hit.getPos(),
                            stack.getNbt().getString(TAG));
                }
            }
            return TypedActionResult.pass(stack);
        });
    }

    // /strike nuke <x> <z>  và  /strike stab <x> <z>
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> aim(
            String type) {
        return literal(type).then(argument("x", IntegerArgumentType.integer())
                .then(argument("z", IntegerArgumentType.integer()).executes(c -> {
                    ServerPlayerEntity player = c.getSource().getPlayerOrThrow();
                    Strikes.fireAt(c.getSource().getWorld(), player,
                            IntegerArgumentType.getInteger(c, "x"),
                            IntegerArgumentType.getInteger(c, "z"), type);
                    return 1;
                })));
    }

    private static int give(ServerCommandSource source, String type)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.getOrCreateNbt().putString(TAG, type);
        rod.setCustomName(Text.literal(type.equals("nuke") ? "Cần câu Nuke" : "Cần câu Stab"));
        if (!player.getInventory().insertStack(rod)) {
            player.dropItem(rod, false);
        }
        return 1;
    }
}
