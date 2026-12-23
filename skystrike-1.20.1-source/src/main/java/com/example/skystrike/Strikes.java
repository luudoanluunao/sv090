package com.example.skystrike;

import net.minecraft.entity.TntEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

final class Strikes {
    static void call(ServerWorld world, ServerPlayerEntity owner, Vec3d target, String type) {
        if (type.equals("nuke")) {
            nuke(world, owner, target);
        } else if (type.equals("stab")) {
            stab(world, owner, target);
        }
    }

    // 5 vòng tròn TNT rơi từ trên cao
    private static void nuke(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        spawn(world, owner, target.add(0, 40, 0), 80);
        for (int ring = 1; ring <= 5; ring++) {
            int count = ring * 8;
            double radius = ring * 4;
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2 * i / count;
                spawn(world, owner, target.add(Math.cos(angle) * radius, 40,
                        Math.sin(angle) * radius), 80);
            }
        }
    }

    // Một cột TNT khoan từ mục tiêu xuống đáy, tối đa 30 quả
    private static void stab(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        double y = target.y;
        for (int i = 0; i < 30 && y > world.getBottomY(); i++, y -= 3) {
            spawn(world, owner, new Vec3d(target.x, y, target.z), 10);
        }
    }

    private static void spawn(ServerWorld world, ServerPlayerEntity owner, Vec3d pos, int fuse) {
        if (!world.getGameRules().getBoolean(SkyStrike.BLOCK_DAMAGE)) {
            // Không phá block: nổ ngay tại độ cao mục tiêu
            double y = fuse == 80 ? pos.y - 40 : pos.y;
            world.createExplosion(null, pos.x, y, pos.z, 4.0f, World.ExplosionSourceType.NONE);
            return;
        }
        TntEntity tnt = new TntEntity(world, pos.x, pos.y, pos.z, owner);
        tnt.setVelocity(Vec3d.ZERO);
        tnt.setFuse(fuse);
        world.spawnEntity(tnt);
    }
}
