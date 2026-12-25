package com.example.skystrike;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.state.property.Properties;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.Box;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class Strikes {
    // số TNT của từng vòng, từ trong ra ngoài
    private static final int[] RING_COUNTS = {24, 48, 56, 52, 65, 78, 90, 103, 116, 128};
    private static final double RING_GAP = 5.0;   // khoảng cách giữa các vòng
    private static final int BURST_AFTER = 20;    // tick trước khi quả lõi bung ra

    // Mỗi việc chạy 1 lần mỗi tick, trả về true khi đã xong
    private static final List<BooleanSupplier> TASKS = new ArrayList<>();

    private static final List<Runnable> RELEASES = new ArrayList<>();

    static {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            RELEASES.forEach(Runnable::run);
            RELEASES.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (BooleanSupplier task : new ArrayList<>(TASKS)) {
                if (task.getAsBoolean()) {
                    TASKS.remove(task);
                }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> TASKS.clear());
    }

    // Giữ tải khu vực mục tiêu, bắn, rồi trả lại sau 30 giây
    static void fire(ServerWorld world, ServerPlayerEntity owner, Vec3d target, String type) {
        // Luôn giữ tải khu vực để TNT vòng ngoài không đứng im; chỉ bắn xa mới phải đợi
        boolean near = Math.hypot(target.x - owner.getX(), target.z - owner.getZ()) < 64;
        int delay = near ? 1 : 40;
        int cx = ((int) Math.floor(target.x)) >> 4;
        int cz = ((int) Math.floor(target.z)) >> 4;
        List<int[]> forced = new ArrayList<>();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                if (world.setChunkForced(cx + dx, cz + dz, true)) {
                    forced.add(new int[] {cx + dx, cz + dz});
                }
            }
        }
        Runnable release = () -> forced.forEach(c -> world.setChunkForced(c[0], c[1], false));
        RELEASES.add(release);
        int[] age = {0};
        TASKS.add(() -> {
            age[0]++;
            if (age[0] == delay) {
                call(world, owner, target, type);
            }
            if (age[0] < 600) {
                return false;
            }
            release.run();
            RELEASES.remove(release);
            return true;
        });
    }

    // Tải chunk của buồng stasis. Chỉ hoạt động nếu có ngọc ender của người chơi trong buồng
    static void pressPlate(ServerWorld world, ServerPlayerEntity player, BlockPos pos) {
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        List<int[]> forced = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.setChunkForced(cx + dx, cz + dz, true)) {
                    forced.add(new int[] {cx + dx, cz + dz});
                }
            }
        }
        Runnable release = () -> forced.forEach(c -> world.setChunkForced(c[0], c[1], false));
        RELEASES.add(release);
        int[] age = {0};
        List<EnderPearlEntity> pearls = new ArrayList<>();
        BooleanSupplier finish = () -> {
            release.run();
            RELEASES.remove(release);
            return true;
        };
        TASKS.add(() -> {
            age[0]++;
            if (age[0] < 40) {
                return false;
            }
            if (age[0] == 40) {
                pearls.addAll(world.getEntitiesByClass(EnderPearlEntity.class,
                        new Box(pos).expand(8), pearl -> {
                            NbtCompound nbt = pearl.writeNbt(new NbtCompound());
                            return nbt.containsUuid("Owner")
                                    && nbt.getUuid("Owner").equals(player.getUuid());
                        }));
                // Đóng mọi cửa sập đang mở quanh ngọc (cách tối đa 2 block)
                int closed = 0;
                for (EnderPearlEntity pearl : pearls) {
                    for (BlockPos near : BlockPos.iterateOutwards(pearl.getBlockPos(), 2, 2, 2)) {
                        BlockState state = world.getBlockState(near);
                        if (state.getBlock() instanceof TrapdoorBlock && state.get(Properties.OPEN)) {
                            world.setBlockState(near, state.with(Properties.OPEN, false), 3);
                            closed++;
                        }
                    }
                }
                if (closed == 0) {
                    player.sendMessage(Text.literal(pearls.isEmpty()
                            ? "Buồng stasis không có ngọc ender của bạn"
                            : "Không thấy cửa sập đang mở cạnh ngọc"), false);
                    return finish.getAsBoolean();
                }
                return false;
            }
            // Cùng chiều thì game tự tele. Khác chiều: đợi ngọc rơi trúng đất rồi mới đưa về
            for (EnderPearlEntity pearl : pearls) {
                if (pearl.isRemoved()) {
                    if (!player.isDisconnected() && player.isAlive()
                            && player.getServerWorld() != world) {
                        player.teleport(world, pearl.getX(), pearl.getY(), pearl.getZ(),
                                player.getYaw(), player.getPitch());
                        player.damage(world.getDamageSources().fall(), 5.0f);
                    }
                    return finish.getAsBoolean();
                }
            }
            return age[0] >= 200 && finish.getAsBoolean();
        });
    }

    // Bắn theo toạ độ: tự tìm độ cao mặt đất
    static void fireAt(ServerWorld world, ServerPlayerEntity owner, int x, int z, String type) {
        world.getChunk(x >> 4, z >> 4);
        int y = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z);
        fire(world, owner, new Vec3d(x + 0.5, y, z + 0.5), type);
    }

    private static void call(ServerWorld world, ServerPlayerEntity owner, Vec3d target, String type) {
        if (type.equals("nuke")) {
            nuke(world, owner, target);
        } else if (type.equals("groundnuke")) {
            groundNuke(world, owner, target);
        } else if (type.equals("rework")) {
            rework(world, owner, target);
        } else if (type.equals("cubic")) {
            cubic(world, owner, target);
        } else if (type.equals("stab")) {
            stab(world, owner, target);
        }
    }

    // Một quả lõi rơi xuống, rồi bung thành 10 vòng toả ra. Không có âm thanh riêng.
    private static void nuke(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        TntEntity core = spawn(world, owner, target.add(0, 100, 0), Vec3d.ZERO, 200);
        int[] age = {0};
        TASKS.add(() -> {
            if (++age[0] < BURST_AFTER) {
                return false;
            }
            Vec3d from = core.getPos();
            core.discard();
            burst(world, owner, target, from);
            return true;
        });
    }

    private static void burst(ServerWorld world, ServerPlayerEntity owner,
                              Vec3d target, Vec3d from) {
        boolean damage = world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE);
        List<TntEntity> falling = new ArrayList<>();
        // Một quả ở tâm, rồi 10 vòng bán kính 6 đến 51 block
        if (damage) {
            falling.add(spawn(world, owner, from, Vec3d.ZERO, 200));
        }
        for (int ring = 0; ring < RING_COUNTS.length; ring++) {
            int count = RING_COUNTS[ring];
            double radius = 6 + ring * RING_GAP;
            for (int i = 0; i < count; i++) {
                // xê dịch ngẫu nhiên dọc theo vòng, tạo cụm dày và khoảng hở
                double offset = (world.random.nextDouble() - 0.5) * 3;
                double angle = Math.PI * 2 * (i + offset) / count;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                if (damage) {
                    double speed = radius / 41.2;
                    TntEntity tnt = spawn(world, owner, from,
                            new Vec3d(cos * speed, 0, sin * speed), 200);
                    falling.add(tnt);
                } else {
                    world.createExplosion(null, target.x + cos * radius, target.y,
                            target.z + sin * radius, 4.0f, World.ExplosionSourceType.NONE);
                }
            }
        }
        // Quả nào chạm block thì nổ, không xuyên qua
        TASKS.add(() -> {
            falling.removeIf(tnt -> {
                if (tnt.isOnGround()) {
                    tnt.setFuse(1);
                    return true;
                }
                return tnt.isRemoved();
            });
            return falling.isEmpty();
        });
    }

    // TNT hiện ngay tại toạ độ rồi bay ngang toả thành các vòng, sau 2 giây thì nổ
    private static void groundNuke(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        if (!world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)) {
            burst(world, owner, target, target); // chế độ không phá block
            return;
        }
        spawn(world, owner, target, Vec3d.ZERO, 40).setNoGravity(true);
        for (int ring = 0; ring < RING_COUNTS.length; ring++) {
            int count = RING_COUNTS[ring];
            double speed = (6 + ring * RING_GAP) / 27.7; // bay đủ bán kính sau 40 tick
            for (int i = 0; i < count; i++) {
                double offset = (world.random.nextDouble() - 0.5) * 3;
                double angle = Math.PI * 2 * (i + offset) / count;
                TntEntity tnt = spawn(world, owner, target,
                        new Vec3d(Math.cos(angle) * speed, 0, Math.sin(angle) * speed), 40);
                tnt.setNoGravity(true);
            }
        }
    }

    // Nuke Rework theo ảnh: 2 vòng liền nét, 2 vòng đứt đoạn, bên ngoài là chấm rải thưa
    private static void rework(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        List<TntEntity> falling = new ArrayList<>();
        double[] radii = {6, 11, 17, 23};
        int[] counts = {48, 80, 60, 56};
        for (int ring = 0; ring < radii.length; ring++) {
            for (int i = 0; i < counts[ring]; i++) {
                double angle = Math.PI * 2 * i / counts[ring];
                // hai vòng ngoài bỏ bớt từng đoạn để thành nét đứt
                if (ring >= 2 && (i / 5) % 3 == 2) {
                    continue;
                }
                scatter(world, owner, target, radii[ring], angle, falling);
            }
        }
        // Vùng ngoài: mỗi vòng ít quả, lệch ngẫu nhiên cả góc lẫn bán kính
        for (int ring = 0; ring < 7; ring++) {
            double radius = 29 + ring * 5;
            int count = 30 + ring * 3;
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2 * (i + world.random.nextDouble()) / count;
                scatter(world, owner, target,
                        radius + (world.random.nextDouble() - 0.5) * 3, angle, falling);
            }
        }
        TASKS.add(() -> {
            falling.removeIf(tnt -> {
                if (tnt.isOnGround()) {
                    tnt.setFuse(1);
                    return true;
                }
                return tnt.isRemoved();
            });
            return falling.isEmpty();
        });
    }

    // Toả từ một điểm cao 72 block; TNT bay tới đúng bán kính khi xuống tới mục tiêu
    private static void scatter(ServerWorld world, ServerPlayerEntity owner, Vec3d target,
                                double radius, double angle, List<TntEntity> falling) {
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        if (!world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)) {
            world.createExplosion(null, target.x + cos * radius, target.y,
                    target.z + sin * radius, 4.0f, World.ExplosionSourceType.NONE);
            return;
        }
        double speed = radius / 38.8;
        falling.add(spawn(world, owner, target.add(0, 72, 0),
                new Vec3d(cos * speed, 0, sin * speed), 200));
    }

    // Kiểu pháo cubicmetre: 1 quả TNT rơi 1,5 giây rồi bung ra, tất cả nổ cùng lúc
    private static void cubic(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        if (!world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)) {
            burst(world, owner, target, target); // chế độ không phá block
            return;
        }
        TntEntity core = spawn(world, owner, target.add(0, 100, 0), Vec3d.ZERO, 200);
        int[] age = {0};
        TASKS.add(() -> {
            if (++age[0] < 30) {
                return false;
            }
            Vec3d from = core.getPos();
            core.discard();
            spawn(world, owner, from, Vec3d.ZERO, 82);
            for (int ring = 0; ring < RING_COUNTS.length; ring++) {
                int count = RING_COUNTS[ring];
                // bay 82 tick thì đi được vận tốc x 40.45 block
                double speed = (6 + ring * RING_GAP) / 40.45;
                for (int i = 0; i < count; i++) {
                    double offset = (world.random.nextDouble() - 0.5) * 3;
                    double angle = Math.PI * 2 * (i + offset) / count;
                    spawn(world, owner, from,
                            new Vec3d(Math.cos(angle) * speed, 0, Math.sin(angle) * speed), 82);
                }
            }
            return true;
        });
    }

    // Cột TNT thật từ trên mặt đất xuống tới đáy, nổ cùng lúc
    private static void stab(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        boolean damage = world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE);
        for (double y = target.y + 15; y > world.getBottomY(); y -= 1) {
            if (damage) {
                TntEntity tnt = spawn(world, owner, new Vec3d(target.x, y, target.z),
                        Vec3d.ZERO, 2);
                tnt.setNoGravity(true); // giữ nguyên vị trí thành cột
            } else {
                world.createExplosion(null, target.x, y, target.z, 4.0f,
                        World.ExplosionSourceType.NONE);
            }
        }
        sound(world, target, SoundEvents.ENTITY_GENERIC_EXPLODE, 1.5f);
    }

    private static TntEntity spawn(ServerWorld world, ServerPlayerEntity owner,
                                   Vec3d pos, Vec3d velocity, int fuse) {
        TntEntity tnt = new TntEntity(world, pos.x, pos.y, pos.z, owner);
        tnt.setVelocity(velocity);
        tnt.setFuse(fuse);
        world.spawnEntity(tnt);
        return tnt;
    }

    private static void sound(ServerWorld world, Vec3d pos,
                              net.minecraft.sound.SoundEvent event, float pitch) {
        world.playSound(null, pos.x, pos.y, pos.z, event, SoundCategory.PLAYERS, 4.0f, pitch);
    }
}
