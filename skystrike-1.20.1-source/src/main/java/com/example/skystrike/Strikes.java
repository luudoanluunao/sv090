package com.example.skystrike;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.TntEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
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

    static {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (BooleanSupplier task : new ArrayList<>(TASKS)) {
                if (task.getAsBoolean()) {
                    TASKS.remove(task);
                }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> TASKS.clear());
    }

    static void call(ServerWorld world, ServerPlayerEntity owner, Vec3d target, String type) {
        if (type.equals("nuke")) {
            nuke(world, owner, target);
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
                    falling.add(spawn(world, owner, from,
                            new Vec3d(cos * speed, 0, sin * speed), 200));
                } else {
                    world.createExplosion(null, target.x + cos * radius, target.y,
                            target.z + sin * radius, 4.0f, World.ExplosionSourceType.NONE);
                }
            }
        }
        // Quả nào chạm đất thì nổ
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

    // Cột TNT thật từ trên mặt đất xuống tới đáy, nổ cùng lúc
    private static void stab(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        boolean damage = world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE);
        for (double y = target.y + 15; y > world.getBottomY(); y -= 1) {
            if (damage) {
                TntEntity tnt = spawn(world, owner, new Vec3d(target.x, y, target.z),
                        Vec3d.ZERO, 30);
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
