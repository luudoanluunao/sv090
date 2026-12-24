package com.example.skystrike;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.math.Vec3d;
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
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public class SkyStrike implements ModInitializer {
    private static final String TAG = "StrikeType";
    private static final String MAGAZINE = "Magazine";
    private static final long COOLDOWN_MS = 0;
    private final Map<UUID, Long> lastUse = new HashMap<>();

    public static GameRules.Key<GameRules.BooleanRule> BLOCK_DAMAGE;

    public static GameRules.Key<GameRules.BooleanRule> EVERYONE;
    private final Set<UUID> standing = new HashSet<>();

    @Override
    public void onInitialize() {
        // false: chỉ OP được lấy và dùng. true: ai cũng được
        EVERYONE = GameRuleRegistry.register("skystrikeEveryone",
                GameRules.Category.MISC, GameRuleFactory.createBooleanRule(false));

        // Bước lên máy thì menu tự hiện, chỉ 1 lần cho tới khi bước ra
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                boolean onMachine = player.getServerWorld()
                        .getBlockState(player.getBlockPos().down()).isOf(Blocks.LODESTONE);
                if (!onMachine) {
                    standing.remove(player.getUuid());
                } else if (allowed(player)
                        && player.currentScreenHandler == player.playerScreenHandler
                        && standing.add(player.getUuid())) {
                    openGiveMenu(player);
                }
            }
        });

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

        // /orbital strike magazine add <x> <y> <z> <nuke|stab>  và  ... magazine clear
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
                dispatcher.register(literal("orbital")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(literal("strike").then(literal("magazine")
                                .then(literal("add").then(argument("pos", BlockPosArgumentType.blockPos())
                                        .then(literal("nuke").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "nuke")))
                                        .then(literal("stab").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "stab")))))
                                .then(literal("clear").executes(c -> clear(c.getSource())))))));

        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            // fishHook != null nghĩa là người chơi đang thu cần
            if (!(world instanceof ServerWorld serverWorld)
                    || !(player instanceof ServerPlayerEntity serverPlayer)
                    || !stack.isOf(Items.FISHING_ROD)
                    || player.fishHook == null
                    || !allowed(serverPlayer)) {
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
            // Cần có băng đạn: bắn mục tiêu đầu tiên rồi bỏ nó ra
            if (stack.getNbt() != null && stack.getNbt().contains(MAGAZINE)) {
                NbtList magazine = stack.getNbt().getList(MAGAZINE, NbtElement.COMPOUND_TYPE);
                if (!magazine.isEmpty()) {
                    NbtCompound shot = magazine.getCompound(0);
                    Strikes.fire(serverWorld, serverPlayer, new Vec3d(shot.getInt("x") + 0.5,
                            shot.getInt("y"), shot.getInt("z") + 0.5),
                            // Nuke trong băng đạn: toả ra ngay tại toạ độ, không rơi từ trời
                            shot.getString("type").equals("nuke")
                                    ? "groundnuke" : shot.getString("type"));
                    magazine.remove(0);
                    player.sendMessage(Text.literal("Đã bắn, còn " + magazine.size()), true);
                    if (magazine.isEmpty()) {
                        stack.getNbt().remove(MAGAZINE);
                    }
                    player.fishHook.discard();
                    stack.damage(4, serverPlayer, p -> p.sendToolBreakStatus(hand));
                    return TypedActionResult.success(stack);
                }
            }

            if (stack.getNbt() == null || !stack.getNbt().contains(TAG)) {
                return TypedActionResult.pass(stack);
            }

            if (stack.getNbt().getString(TAG).equals("stasis")) {
                ServerWorld chamberWorld = serverWorld.getServer().getWorld(RegistryKey.of(
                        RegistryKeys.WORLD,
                        new Identifier(stack.getNbt().getString("StasisDim"))));
                if (chamberWorld == null) {
                    player.sendMessage(Text.literal("Không tìm thấy chiều của buồng"), true);
                    return TypedActionResult.pass(stack);
                }
                Strikes.pressPlate(chamberWorld, serverPlayer,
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
                    // Link chỉ dùng được 1 lần: gỡ ra, muốn bắn nữa thì link lại
                    stack.getNbt().remove(TAG);
                    String name = stack.getName().getString();
                    if (name.equals("Nuke Shot") || name.equals("Stab Shot")) {
                        stack.removeCustomName();
                    }
                    // Tự thu phao để chỉ trừ đúng 4 độ bền, không cộng thêm phần của game
                    player.fishHook.discard();
                    stack.damage(4, serverPlayer, p -> p.sendToolBreakStatus(hand));
                    return TypedActionResult.success(stack);
                }
            }
            return TypedActionResult.pass(stack);
        });
    }

    private static boolean allowed(ServerPlayerEntity player) {
        return player.hasPermissionLevel(2)
                || player.getServerWorld().getGameRules().getBoolean(EVERYONE);
    }

    // Điều kiện lấy đồ: có quyền và đang đứng trên đá nam châm
    private static boolean canUseMachine(ServerPlayerEntity player) {
        if (!allowed(player)) {
            player.sendMessage(Text.literal("Bạn không có quyền dùng máy Orbital"), false);
            return false;
        }
        if (!player.getServerWorld().getBlockState(player.getBlockPos().down())
                .isOf(Blocks.LODESTONE)) {
            player.sendMessage(Text.literal(
                    "Hãy đứng trên máy Orbital (đá nam châm)"), false);
            return false;
        }
        return true;
    }

    private static void openGiveMenu(ServerPlayerEntity player) {
        SimpleInventory items = new SimpleInventory(27);
        items.setStack(11, new ItemStack(Items.TNT).setCustomName(Text.literal("Lấy Nuke Shot")));
        items.setStack(15, new ItemStack(Items.ARROW).setCustomName(Text.literal("Lấy Stab Shot")));
        player.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inventory, p) -> new GiveMenu(syncId, inventory, items),
                Text.literal("Máy Orbital")));
    }

    private static class GiveMenu extends GenericContainerScreenHandler {
        GiveMenu(int syncId, PlayerInventory inventory, Inventory items) {
            super(ScreenHandlerType.GENERIC_9X3, syncId, inventory, items, 3);
        }

        @Override
        public void onSlotClick(int slot, int button, SlotActionType action, PlayerEntity player) {
            if ((slot == 11 || slot == 15) && player instanceof ServerPlayerEntity serverPlayer) {
                if (canUseMachine(serverPlayer)) {
                    giveRod(serverPlayer, slot == 11 ? "nuke" : "stab");
                }
                serverPlayer.closeHandledScreen();
            }
            syncState();
        }

        @Override
        public ItemStack quickMove(PlayerEntity player, int slot) {
            return ItemStack.EMPTY;
        }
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

    private static int load(ServerCommandSource source, BlockPos pos, String type)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ItemStack rod = source.getPlayerOrThrow().getMainHandStack();
        if (!rod.isOf(Items.FISHING_ROD)) {
            source.sendError(Text.literal("Hãy cầm cần câu ở tay chính"));
            return 0;
        }
        NbtList magazine = rod.getOrCreateNbt().getList(MAGAZINE, NbtElement.COMPOUND_TYPE);
        NbtCompound shot = new NbtCompound();
        shot.putInt("x", pos.getX());
        shot.putInt("y", pos.getY());
        shot.putInt("z", pos.getZ());
        shot.putString("type", type);
        magazine.add(shot);
        rod.getOrCreateNbt().put(MAGAZINE, magazine);
        source.sendFeedback(() -> Text.literal(
                "Đã nạp " + type + ", băng đạn có " + magazine.size()), false);
        return 1;
    }

    private static int clear(ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ItemStack rod = source.getPlayerOrThrow().getMainHandStack();
        if (rod.getNbt() != null) {
            rod.getNbt().remove(MAGAZINE);
        }
        source.sendFeedback(() -> Text.literal("Đã xoá băng đạn"), false);
        return 1;
    }

    private static int give(ServerCommandSource source, String type)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        giveRod(player, type);
        return 1;
    }

    private static void giveRod(ServerPlayerEntity player, String type) {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.getOrCreateNbt().putString(TAG, type);
        rod.setCustomName(Text.literal(type.equals("nuke") ? "Nuke Shot" : "Stab Shot"));
        if (!player.getInventory().insertStack(rod)) {
            player.dropItem(rod, false);
        }
    }
}
