package com.example.skystrike;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.TntEntity;
import net.minecraft.particle.ParticleTypes;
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
    private static final int RINGS = 10;          // số vòng Nuke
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

    // Một quả lõi rơi xuống, rồi bung thành 10 vòng toả ra ngoài
    private static void nuke(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        TntEntity core = spawn(world, owner, target.add(0, 80, 0), Vec3d.ZERO, 200);
        sound(world, target, SoundEvents.ENTITY_WITHER_SPAWN, 0.6f);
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
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER,
                from.x, from.y, from.z, 3, 1, 1, 1, 0);
        sound(world, target, SoundEvents.ENTITY_GENERIC_EXPLODE, 0.5f);

        boolean damage = world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE);
        // TNT rơi khoảng 66 tick; vận tốc ngang = bán kính / 36.8
        for (int ring = 0; ring <= RINGS; ring++) {
            int count = ring == 0 ? 1 : ring * 10;
            double radius = ring * RING_GAP;
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2 * i / count;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                if (damage) {
                    double speed = radius / 36.8;
                    spawn(world, owner, from, new Vec3d(cos * speed, 0, sin * speed), 70);
                } else {
                    world.createExplosion(null, target.x + cos * radius, target.y,
                            target.z + sin * radius, 4.0f, World.ExplosionSourceType.NONE);
                }
            }
        }
    }

    // Tia sáng từ trời, một quả TNT rơi xuống, rồi khoan dần tới đáy
    private static void stab(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        TntEntity core = spawn(world, owner, target.add(0, 40, 0), Vec3d.ZERO, 200);
        sound(world, target, SoundEvents.ENTITY_WITHER_SPAWN, 1.5f);
        int[] age = {0};
        double[] depth = {target.y};
        TASKS.add(() -> {
            for (int h = 0; h < 40; h++) {
                world.spawnParticles(ParticleTypes.END_ROD,
                        target.x, target.y + h, target.z, 2, 0.15, 0.4, 0.15, 0);
            }
            if (++age[0] < 52) {
                return false;
            }
            core.discard();
            World.ExplosionSourceType type =
                    world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)
                            ? World.ExplosionSourceType.TNT
                            : World.ExplosionSourceType.NONE;
            // 3 tầng mỗi tick để thấy hố khoan sâu dần
            for (int i = 0; i < 3 && depth[0] > world.getBottomY(); i++, depth[0] -= 2) {
                world.createExplosion(null, target.x, depth[0], target.z, 7.0f, type);
            }
            return depth[0] <= world.getBottomY();
        });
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
