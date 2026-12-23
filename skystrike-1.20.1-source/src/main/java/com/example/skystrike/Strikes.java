package com.example.skystrike;

import net.minecraft.entity.TntEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

final class Strikes {
    private static final int NUKE_HEIGHT = 60;
    private static final int NUKE_FUSE = 75;
    private static final int NUKE_RINGS = 8;
    private static final double RING_GAP = 5.0;

    static void call(ServerWorld world, ServerPlayerEntity owner, Vec3d target, String type) {
        if (type.equals("nuke")) {
            nuke(world, owner, target);
        } else if (type.equals("stab")) {
            stab(world, target);
        }
    }

    // Quả ở tâm và 8 vòng tròn đồng tâm, bán kính tới 40 block
    private static void nuke(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        drop(world, owner, target, 0, 0);
        for (int ring = 1; ring <= NUKE_RINGS; ring++) {
            int count = ring * 12;
            double radius = ring * RING_GAP;
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2 * i / count;
                drop(world, owner, target, Math.cos(angle) * radius, Math.sin(angle) * radius);
            }
        }
    }

    private static void drop(ServerWorld world, ServerPlayerEntity owner, Vec3d target,
                             double dx, double dz) {
        if (!world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)) {
            world.createExplosion(null, target.x + dx, target.y, target.z + dz,
                    4.0f, World.ExplosionSourceType.NONE);
            return;
        }
        TntEntity tnt = new TntEntity(world, target.x + dx, target.y + NUKE_HEIGHT,
                target.z + dz, owner);
        tnt.setVelocity(Vec3d.ZERO);
        tnt.setFuse(NUKE_FUSE);
        world.spawnEntity(tnt);
    }

    // Nổ cùng lúc từ mục tiêu xuống đáy thế giới, tạo một giếng sâu
    private static void stab(ServerWorld world, Vec3d target) {
        World.ExplosionSourceType type =
                world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)
                        ? World.ExplosionSourceType.TNT
                        : World.ExplosionSourceType.NONE;
        for (double y = target.y; y > world.getBottomY(); y -= 2) {
            world.createExplosion(null, target.x, y, target.z, 6.0f, type);
        }
    }
}
