package com.example.skystrike;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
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
                    || player.fishHook == null
                    || !serverPlayer.hasPermissionLevel(2)) {
                return TypedActionResult.pass(stack);
            }

            // Phao đang chạm tấm áp lực gỗ: không bao giờ bắn
            if (serverWorld.getBlockState(player.fishHook.getBlockPos())
                    .isIn(BlockTags.WOODEN_PRESSURE_PLATES)) {
                // Chỉ mở menu khi giữ Shift. Bình thường để phao kích hoạt máy (stasis chamber)
                if (serverPlayer.isSneaking()) {
                    openMenu(serverPlayer, hand, player.fishHook.getBlockPos().toImmutable());
                }
                return TypedActionResult.pass(stack);
            }
            if (stack.getNbt() == null || !stack.getNbt().contains(TAG)) {
                return TypedActionResult.pass(stack);
            }

            if (stack.getNbt().getString(TAG).equals("stasis")) {
                String dimension = serverWorld.getRegistryKey().getValue().toString();
                if (!dimension.equals(stack.getNbt().getString("StasisDim"))) {
                    player.sendMessage(Text.literal("Buồng stasis ở chiều khác"), true);
                    return TypedActionResult.pass(stack);
                }
                Strikes.pressPlate(serverWorld, serverPlayer,
                        BlockPos.fromLong(stack.getNbt().getLong("StasisPos")));
                player.sendMessage(Text.literal("Đang kích hoạt buồng stasis..."), true);
                player.fishHook.discard();
                return TypedActionResult.success(stack);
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
                    // Tự thu phao để chỉ trừ đúng 4 độ bền, không cộng thêm phần của game
                    player.fishHook.discard();
                    stack.damage(4, serverPlayer, p -> p.sendToolBreakStatus(hand));
                    return TypedActionResult.success(stack);
                }
            }
            return TypedActionResult.pass(stack);
        });
    }

    private static void openMenu(ServerPlayerEntity player, Hand hand, BlockPos plate) {
        SimpleInventory items = new SimpleInventory(27);
        items.setStack(11, new ItemStack(Items.TNT).setCustomName(Text.literal("Nuke Shot")));
        items.setStack(13, new ItemStack(Items.ENDER_PEARL).setCustomName(Text.literal("Stasis")));
        items.setStack(15, new ItemStack(Items.ARROW).setCustomName(Text.literal("Stab Shot")));
        player.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inventory, p) -> new LinkMenu(syncId, inventory, items, hand, plate),
                Text.literal("Chọn đòn")));
    }

    // Menu kiểu rương: chỉ để bấm, không lấy được đồ
    private static class LinkMenu extends GenericContainerScreenHandler {
        private final Hand hand;
        private final BlockPos plate;

        LinkMenu(int syncId, PlayerInventory inventory, Inventory items, Hand hand,
                 BlockPos plate) {
            super(ScreenHandlerType.GENERIC_9X3, syncId, inventory, items, 3);
            this.hand = hand;
            this.plate = plate;
        }

        @Override
        public void onSlotClick(int slot, int button, SlotActionType action, PlayerEntity player) {
            ItemStack rod = player.getStackInHand(hand);
            if ((slot == 11 || slot == 13 || slot == 15) && rod.isOf(Items.FISHING_ROD)
                    && player instanceof ServerPlayerEntity serverPlayer) {
                String type = slot == 11 ? "nuke" : slot == 13 ? "stasis" : "stab";
                rod.getOrCreateNbt().putString(TAG, type);
                if (slot == 13) {
                    rod.getOrCreateNbt().putLong("StasisPos", plate.asLong());
                    rod.getOrCreateNbt().putString("StasisDim",
                            serverPlayer.getServerWorld().getRegistryKey().getValue().toString());
                }
                player.sendMessage(Text.literal("Đã link " + type), true);
                serverPlayer.closeHandledScreen();
            }
            syncState(); // trả màn hình người chơi về đúng trạng thái
        }

        @Override
        public ItemStack quickMove(PlayerEntity player, int slot) {
            return ItemStack.EMPTY;
        }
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
        rod.setCustomName(Text.literal(type.equals("nuke") ? "Nuke Shot" : "Stab Shot"));
        if (!player.getInventory().insertStack(rod)) {
            player.dropItem(rod, false);
        }
        return 1;
    }
}
