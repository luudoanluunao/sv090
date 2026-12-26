package com.example.skystrike;

import com.mojang.brigadier.arguments.BoolArgumentType;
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
                        // /strike give <loại> [so_luong] [true|false]  (true = dùng vô hạn)
                        .then(literal("give")
                                .then(giveNode("nuke"))
                                .then(giveNode("stab"))
                                .then(giveNode("cubic")))
                        .then(literal("setting")
                                .executes(c -> showSettings(c.getSource()))
                                .then(literal("rings").then(argument("n", IntegerArgumentType.integer(1, 15))
                                        .executes(c -> {
                                            Strikes.rings = IntegerArgumentType.getInteger(c, "n");
                                            return showSettings(c.getSource());
                                        })))
                                .then(literal("size").then(argument("n", IntegerArgumentType.integer(10, 60))
                                        .executes(c -> {
                                            Strikes.size = IntegerArgumentType.getInteger(c, "n");
                                            return showSettings(c.getSource());
                                        })))
                                .then(literal("tnt").then(argument("n", IntegerArgumentType.integer(10, 100))
                                        .executes(c -> {
                                            Strikes.percent = IntegerArgumentType.getInteger(c, "n");
                                            return showSettings(c.getSource());
                                        })))
                                .then(literal("durability").then(argument("n", IntegerArgumentType.integer(1, 64))
                                        .executes(c -> {
                                            Strikes.durability = IntegerArgumentType.getInteger(c, "n");
                                            wearAll(c.getSource());
                                            return showSettings(c.getSource());
                                        })))
                                .then(literal("reset").executes(c -> {
                                    Strikes.rings = 10;
                                    Strikes.size = 51;
                                    Strikes.percent = 100;
                                    Strikes.durability = 4;
                                    wearAll(c.getSource());
                                    return showSettings(c.getSource());
                                })))
                        .then(aim("nuke"))
                        .then(aim("stab"))
                        .then(aim("cubic"))));

        // /orbital strike magazine add <x> <y> <z> <nuke|stab>  và  ... magazine clear
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
                dispatcher.register(literal("orbital")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(literal("strike")
                                .then(literal("link").then(literal("magazine")
                                        .executes(c -> linkMagazine(c.getSource(), false))
                                        .then(argument("number", IntegerArgumentType.integer(1))
                                                .executes(c -> linkOne(c.getSource(),
                                                        IntegerArgumentType.getInteger(c, "number"))))
                                        .then(literal("multi")
                                                .executes(c -> linkMagazine(c.getSource(), true)))))
                                .then(literal("magazine")
                                .then(literal("add").then(argument("pos", BlockPosArgumentType.blockPos())
                                        .then(literal("nuke").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "nuke")))
                                        .then(literal("stab").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "stab")))
                                        .then(literal("ground").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "ground")))
                                        .then(literal("cubic").executes(c -> load(c.getSource(),
                                                BlockPosArgumentType.getBlockPos(c, "pos"), "cubic")))))
                                .then(literal("list").executes(c -> list(c.getSource())))
                                .then(literal("remove").then(argument("number", IntegerArgumentType.integer(1))
                                        .executes(c -> remove(c.getSource(),
                                                IntegerArgumentType.getInteger(c, "number")))))
                                .then(literal("fire")
                                        .executes(c -> fireList(c.getSource(), 0))
                                        .then(argument("number", IntegerArgumentType.integer(1))
                                                .executes(c -> fireList(c.getSource(),
                                                        IntegerArgumentType.getInteger(c, "number")))))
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
                if (!magazine.isEmpty() && stack.getNbt().getBoolean("MagazineMulti")) {
                    // Multi: một lần thu cần bắn hết
                    for (int i = 0; i < magazine.size(); i++) {
                        fireShot(serverWorld, serverPlayer, magazine.getCompound(i));
                    }
                    player.sendMessage(Text.literal("Đã bắn " + magazine.size() + " phát"), true);
                    stack.getNbt().remove(MAGAZINE);
                    stack.getNbt().remove("MagazineMulti");
                    player.fishHook.discard();
                    stack.damage(4, serverPlayer, p -> p.sendToolBreakStatus(hand));
                    return TypedActionResult.success(stack);
                }
                if (!magazine.isEmpty()) {
                    NbtCompound shot = magazine.getCompound(0);
                    fireShot(serverWorld, serverPlayer, shot);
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
                    String type = stack.getNbt().getString(TAG);
                    if (type.equals("cubic") && stack.getNbt().contains("CubicCount")) {
                        type = "cubic:" + stack.getNbt().getInt("CubicCount")
                                + ":" + stack.getNbt().getInt("CubicSize");
                    }
                    Strikes.fire(serverWorld, serverPlayer, hit.getPos(), type);
                    player.fishHook.discard();
                    // Cần "inf": giữ link và không trừ độ bền
                    if (!stack.getNbt().getBoolean("Infinite")) {
                        // Link chỉ dùng được 1 lần: gỡ ra, muốn bắn nữa thì link lại
                        stack.getNbt().remove(TAG);
                        stack.getNbt().remove("CubicCount");
                        stack.getNbt().remove("CubicSize");
                        String name = stack.getName().getString();
                        if (name.equals("Nuke Shot") || name.equals("Stab Shot")
                                || name.startsWith("Cubic Nuke")) {
                            stack.removeCustomName();
                        }
                        stack.damage(4, serverPlayer, p -> p.sendToolBreakStatus(hand));
                    }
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
        items.setStack(14, new ItemStack(Items.TNT_MINECART).setCustomName(Text.literal("Lấy Cubic Nuke")));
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
            if ((slot == 11 || slot == 14 || slot == 15) && player instanceof ServerPlayerEntity serverPlayer) {
                if (canUseMachine(serverPlayer)) {
                    giveRod(serverPlayer, slot == 11 ? "nuke"
                            : slot == 14 ? "cubic" : "stab");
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
        items.setStack(14, new ItemStack(Items.TNT_MINECART).setCustomName(Text.literal("Cubic Nuke")));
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
            if ((slot == 11 || (slot >= 13 && slot <= 15)) && rod.isOf(Items.FISHING_ROD)
                    && player instanceof ServerPlayerEntity serverPlayer) {
                String type = slot == 11 ? "nuke"
                        : slot == 13 ? "stasis" : slot == 14 ? "cubic" : "stab";
                rod.getOrCreateNbt().putString(TAG, type);
                rod.getOrCreateNbt().remove("CubicCount");
                rod.getOrCreateNbt().remove("Infinite");
                if (slot == 13) {
                    rod.getOrCreateNbt().putLong("StasisPos", plate.asLong());
                    rod.getOrCreateNbt().putString("StasisDim",
                            serverPlayer.getServerWorld().getRegistryKey().getValue().toString());
                }
                if (slot != 13) {
                    wear(rod, 1);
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

    // Băng đạn đã nạp nhưng chưa gắn vào cần, mỗi người chơi một cái
    private final Map<UUID, NbtList> pending = new HashMap<>();

    private int load(ServerCommandSource source, BlockPos pos, String type)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        NbtList magazine = pending.computeIfAbsent(
                source.getPlayerOrThrow().getUuid(), id -> new NbtList());
        NbtCompound shot = new NbtCompound();
        shot.putInt("x", pos.getX());
        shot.putInt("y", pos.getY());
        shot.putInt("z", pos.getZ());
        shot.putString("type", type);
        magazine.add(shot);
        source.sendFeedback(() -> Text.literal("Đã nạp " + type + ", băng đạn có "
                + magazine.size() + ". Gõ /orbital strike link magazine"), false);
        return 1;
    }

    // Gắn đúng một dòng trong danh sách vào cần đang cầm
    private int linkOne(ServerCommandSource source, int number)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        ItemStack rod = player.getMainHandStack();
        NbtList loaded = pending.get(player.getUuid());
        if (!rod.isOf(Items.FISHING_ROD) || loaded == null || number > loaded.size()) {
            source.sendError(Text.literal("Cầm cần câu và chọn số có trong list"));
            return 0;
        }
        NbtList one = new NbtList();
        one.add(loaded.getCompound(number - 1).copy());
        loaded.remove(number - 1);
        rod.getOrCreateNbt().put(MAGAZINE, one);
        rod.getOrCreateNbt().putBoolean("MagazineMulti", false);
        wear(rod, 1);
        source.sendFeedback(() -> Text.literal("Đã gắn dòng " + number + " vào cần"), false);
        return 1;
    }

    private static String displayName(String type) {
        return switch (type) {
            case "nuke" -> "Nuke Shot";
            case "stab" -> "Stab Shot";
            case "cubic" -> "Cubic Nuke";
            default -> type;
        };
    }

    private int linkMagazine(ServerCommandSource source, boolean multi)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        ItemStack rod = player.getMainHandStack();
        NbtList loaded = pending.get(player.getUuid());
        if (!rod.isOf(Items.FISHING_ROD) || loaded == null) {
            source.sendError(Text.literal("Hãy nạp đạn trước và cầm cần câu ở tay chính"));
            return 0;
        }
        rod.getOrCreateNbt().put(MAGAZINE, loaded);
        rod.getOrCreateNbt().putBoolean("MagazineMulti", multi);
        wear(rod, multi ? 1 : loaded.size());
        pending.remove(player.getUuid());
        source.sendFeedback(() -> Text.literal("Đã gắn " + loaded.size() + " phát vào cần"), false);
        return 1;
    }

    // Băng đang nạp; nếu không có thì là băng trong cần đang cầm
    private NbtList currentMagazine(ServerPlayerEntity player) {
        NbtList loaded = pending.get(player.getUuid());
        if (loaded != null) {
            return loaded;
        }
        NbtCompound nbt = player.getMainHandStack().getNbt();
        return nbt == null ? new NbtList() : nbt.getList(MAGAZINE, NbtElement.COMPOUND_TYPE);
    }

    private int remove(ServerCommandSource source, int number)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        NbtList magazine = currentMagazine(source.getPlayerOrThrow());
        if (number > magazine.size()) {
            source.sendError(Text.literal("Không có dòng số " + number));
            return 0;
        }
        magazine.remove(number - 1);
        source.sendFeedback(() -> Text.literal("Đã xoá dòng " + number), false);
        return 1;
    }

    private static void fireShot(ServerWorld world, ServerPlayerEntity player, NbtCompound shot) {
        String type = shot.getString("type");
        Strikes.fire(world, player, new Vec3d(shot.getInt("x") + 0.5,
                shot.getInt("y"), shot.getInt("z") + 0.5),
                // ground: TNT hiện ngay tại toạ độ rồi toả ra
                type.equals("ground") ? "groundnuke" : type);
    }

    private int list(ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        show(source, "Chưa gắn vào cần:", pending.getOrDefault(player.getUuid(), new NbtList()));
        NbtCompound nbt = player.getMainHandStack().getNbt();
        if (nbt != null && nbt.contains(MAGAZINE)) {
            show(source, "Trong cần đang cầm:",
                    nbt.getList(MAGAZINE, NbtElement.COMPOUND_TYPE));
        }
        return 1;
    }

    private static void show(ServerCommandSource source, String title, NbtList shots) {
        source.sendFeedback(() -> Text.literal(title + (shots.isEmpty() ? " (trống)" : "")), false);
        for (int i = 0; i < shots.size(); i++) {
            NbtCompound shot = shots.getCompound(i);
            String line = (i + 1) + ". " + shot.getString("type") + "  " + shot.getInt("x")
                    + " " + shot.getInt("y") + " " + shot.getInt("z");
            source.sendFeedback(() -> Text.literal(line), false);
        }
    }

    // number = 0: bắn hết danh sách; khác 0: bắn đúng dòng đó
    private int fireList(ServerCommandSource source, int number)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        NbtList shots = pending.get(player.getUuid());
        if (shots == null || shots.isEmpty() || number > shots.size()) {
            source.sendError(Text.literal("Không có phát đó trong danh sách"));
            return 0;
        }
        if (number > 0) {
            fireShot(source.getWorld(), player, shots.getCompound(number - 1));
            shots.remove(number - 1);
        } else {
            for (int i = 0; i < shots.size(); i++) {
                fireShot(source.getWorld(), player, shots.getCompound(i));
            }
            shots.clear();
        }
        source.sendFeedback(() -> Text.literal("Đã bắn, còn " + shots.size()), false);
        return 1;
    }

    private int clear(ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        pending.remove(player.getUuid());
        ItemStack rod = player.getMainHandStack();
        if (rod.getNbt() != null) {
            rod.getNbt().remove(MAGAZINE);
        }
        source.sendFeedback(() -> Text.literal("Đã xoá băng đạn"), false);
        return 1;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> giveNode(
            String type) {
        return literal(type)
                .executes(c -> give(c.getSource(), type, 1, false))
                .then(argument("so_luong", IntegerArgumentType.integer(1, 36))
                        .executes(c -> give(c.getSource(), type,
                                IntegerArgumentType.getInteger(c, "so_luong"), false))
                        .then(argument("inf", BoolArgumentType.bool())
                                .executes(c -> give(c.getSource(), type,
                                        IntegerArgumentType.getInteger(c, "so_luong"),
                                        BoolArgumentType.getBool(c, "inf")))));
    }

    // so_luong là số cần câu
    private static int give(ServerCommandSource source, String type, int amount, boolean infinite)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        for (int i = 0; i < amount; i++) {
            giveRod(player, type, infinite);
        }
        return amount;
    }

    // Đặt độ bền còn lại của cần; ít nhất đủ cho số phát đang nạp
    private static void wear(ItemStack rod, int shots) {
        int left = Math.max(Strikes.durability, 4 * (shots - 1) + 1);
        rod.setDamage(Math.max(0, rod.getMaxDamage() - left));
    }

    // Áp dụng cho mọi cần Orbital trong túi của người chơi đang online
    private static void wearAll(ServerCommandSource source) {
        for (ServerPlayerEntity player : source.getServer().getPlayerManager().getPlayerList()) {
            for (int i = 0; i < player.getInventory().size(); i++) {
                ItemStack rod = player.getInventory().getStack(i);
                if (!rod.isOf(Items.FISHING_ROD) || rod.getNbt() == null) {
                    continue;
                }
                String type = rod.getNbt().getString(TAG);
                boolean loaded = rod.getNbt().contains(MAGAZINE);
                if (loaded || (!type.isEmpty() && !type.equals("stasis"))) {
                    NbtList magazine = rod.getNbt().getList(MAGAZINE, NbtElement.COMPOUND_TYPE);
                    wear(rod, rod.getNbt().getBoolean("MagazineMulti") ? 1 : magazine.size());
                }
            }
        }
    }

    private static int showSettings(ServerCommandSource source) {
        source.sendFeedback(() -> Text.literal("rings=" + Strikes.rings + "  size=" + Strikes.size
                + "  tnt=" + Strikes.percent + "%  durability=" + Strikes.durability), false);
        return 1;
    }

    private static void giveRod(ServerPlayerEntity player, String type) {
        giveRod(player, type, false);
    }

    private static void giveRod(ServerPlayerEntity player, String type, boolean infinite) {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.getOrCreateNbt().putString(TAG, type);
        rod.getOrCreateNbt().putBoolean("Infinite", infinite);
        wear(rod, 1);
        rod.setCustomName(Text.literal(displayName(type) + (infinite ? " inf" : "")));
        if (!player.getInventory().insertStack(rod)) {
            player.dropItem(rod, false);
        }
    }
}
