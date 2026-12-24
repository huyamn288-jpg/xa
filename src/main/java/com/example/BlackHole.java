package com.example;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import com.mojang.math.Transformation;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import org.joml.Quaternionf;
import org.joml.Vector3f;

// Phases:
//  FALL    : comes from far away (drawn at VIEW distance until it is close)
//  ACTIVE  : lands, digs a round crater, sucks in blocks from all sides (including above)
//  SHRINK  : once everything is sucked in, the hole gets smaller and smaller
//  BOOM    : a shockwave goes out from the center, destroying everything up to BOOM_RADIUS
//  DONE
public final class BlackHole {

	private static final int PH_FALL = 0, PH_ACTIVE = 1, PH_SHRINK = 2, PH_BOOM = 3, PH_DONE = 4;

	private static final double CORE_RADIUS = 6.0;
	private static final double RING_SIZE = 16.0;     // thin bright photon ring just outside the core
	private static final double DISK_SIZE = 64.0;     // flat glowing accretion disk
	private static final double HALO_SIZE = 44.0;     // soft white glow
	private static final double DISK_INNER = 8.0;
	private static final double DISK_OUTER = 24.0;
	private static final double VIEW = 200.0;

	private static final int FALL_TICKS = 200;
	private static final int SPAWN_TICKS = 800;
	private static final int SHRINK_TICKS = 120;
	// Time for the shockwave to clear everything (20 ticks = 1 second). Lower = faster but heavier on the game.
	// Testing on a backup world is recommended before going below 20.
	private static final int BOOM_TICKS = 20;
	private static final double BOOM_RADIUS = 160.0;
	private static final double SUCK_RADIUS = 60.0;
	private static final double PULL = 4.5;
	private static final int PICKUPS_PER_TICK = 12;   // blocks picked up from the world each tick
	private static final int SCAN_UP = 40;            // how high above the ground it looks for blocks
	private static final int SCAN_DOWN = 3;

	private static final double CRATER_MAX = 80.0;
	private static final double CRATER_DEPTH = 12.0;
	private static final int CRATER_TICKS = 1200;
	private static final int THROWN_BLOCKS = 60;

	private static class Piece {
		double x, y, z, vx, vy, vz;
		final BlockState state;
		Piece(double x, double y, double z, BlockState state) {
			this.x = x; this.y = y; this.z = z; this.state = state;
		}
	}

	private static class Hole {
		final ServerLevel level;
		final Vec3 start;
		final Vec3 target;
		final ServerPlayer player;
		final RandomSource random;
		final List<Display.ItemDisplay> displays = new ArrayList<>();
		final List<Piece> pieces = new ArrayList<>();
		Display.ItemDisplay core;
		Display.ItemDisplay ring;
		Display.ItemDisplay disk;
		Display.ItemDisplay halo;
		Vec3 center;
		int age = 0;
		int phase = PH_FALL;
		int phaseAge = 0;
		int impactAge = -1;
		double craterR = 0;
		double boomR = 0;
		double scale = 1.0;
		boolean displaysGone = false;

		Hole(ServerLevel level, Vec3 start, Vec3 target, ServerPlayer player) {
			this.level = level;
			this.start = start;
			this.target = target;
			this.player = player;
			this.random = level.getRandom();
			this.center = start;
		}
	}

	private static final List<Hole> ACTIVE = new ArrayList<>();

	private BlackHole() {}

	public static void spawn(ServerLevel level, Vec3 start, Vec3 target, ServerPlayer player) {
		Hole h = new Hole(level, start, target, player);
		setForced(level, target, true);

		h.core = makeDisplay(level, ExampleMod.BH_SPHERE3D);
		h.core.setBillboardConstraints(Display.BillboardConstraints.FIXED);
		level.addFreshEntity(h.core);
		h.displays.add(h.core);

		h.ring = makeDisplay(level, ExampleMod.BH_RING);
		h.ring.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		level.addFreshEntity(h.ring);
		h.displays.add(h.ring);

		h.halo = makeDisplay(level, ExampleMod.BH_HALO);
		h.halo.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		level.addFreshEntity(h.halo);
		h.displays.add(h.halo);

		// Flat disk lying horizontally, like the disk in the picture
		h.disk = makeDisplay(level, ExampleMod.BH_DISK);
		level.addFreshEntity(h.disk);
		h.displays.add(h.disk);

		updateVisual(h, start);
		ACTIVE.add(h);
		level.playSound(null, start.x, start.y, start.z, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 4.0f, 0.4f);
	}

	// Drawn at VIEW distance when far, scaled to keep the same angular size. Real size when close.
	private static void updateVisual(Hole h, Vec3 real) {
		Vec3 eye = h.player.getEyePosition();
		Vec3 v = real.subtract(eye);
		double d = v.length();
		double f = d > VIEW ? VIEW / d : 1.0;
		f *= h.scale;
		Vec3 p = eye.add(v.scale(d > VIEW ? VIEW / d : 1.0));

		h.core.setPos(p.x, p.y, p.z);
		h.ring.setPos(p.x, p.y, p.z);
		h.halo.setPos(p.x, p.y, p.z);
		h.disk.setPos(p.x, p.y, p.z);
		float coreScale = (float) (CORE_RADIUS * 2 * f / 3.0);
		h.core.setTransformation(new Transformation(new Vector3f(0, 0, 0), new Quaternionf(),
				new Vector3f(coreScale, coreScale, coreScale), new Quaternionf()));
		h.ring.setTransformation(new Transformation(new Vector3f(0, 0, 0), new Quaternionf(),
				new Vector3f((float) (RING_SIZE * f), (float) (RING_SIZE * f), 1f), new Quaternionf()));
		h.halo.setTransformation(new Transformation(new Vector3f(0, 0, 0), new Quaternionf(),
				new Vector3f((float) (HALO_SIZE * f), (float) (HALO_SIZE * f), 1f), new Quaternionf()));
		// Rotated 90 degrees around X so the disk lies flat, tilted a little so it reads as a disk
		h.disk.setTransformation(new Transformation(new Vector3f(0, 0, 0),
				new Quaternionf().rotationX((float) (Math.PI / 2 - 0.18)).mul(new Quaternionf().rotationZ((float) (h.age * 0.08))),
				new Vector3f((float) (DISK_SIZE * f), (float) (DISK_SIZE * f), 1f), new Quaternionf()));
	}

	private static void setForced(ServerLevel level, Vec3 p, boolean forced) {
		int cx = ((int) Math.floor(p.x)) >> 4;
		int cz = ((int) Math.floor(p.z)) >> 4;
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				level.setChunkForced(cx + dx, cz + dz, forced);
			}
		}
	}

	private static Display.ItemDisplay makeDisplay(ServerLevel level, net.minecraft.world.item.Item item) {
		Display.ItemDisplay d = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level);
		d.setItemStack(new ItemStack(item));
		d.setBillboardConstraints(Display.BillboardConstraints.FIXED);
		return d;
	}

	public static void tick(MinecraftServer server) {
		Iterator<Hole> it = ACTIVE.iterator();
		while (it.hasNext()) {
			Hole h = it.next();
			h.age++;
			h.phaseAge++;

			switch (h.phase) {
				case PH_FALL -> fall(h);
				case PH_ACTIVE -> active(h);
				case PH_SHRINK -> shrink(h);
				case PH_BOOM -> boom(h);
				default -> {}
			}

			if (h.phase == PH_DONE) {
				for (Display.ItemDisplay d : h.displays) d.discard();
				setForced(h.level, h.target, false);
				it.remove();
			}
		}
	}

	// Comes from far away, accelerating
	private static void fall(Hole h) {
		double t = Math.min(1.0, h.phaseAge / (double) FALL_TICKS);
		double eased = t * t;
		h.center = new Vec3(
				lerp(h.start.x, h.target.x, eased),
				lerp(h.start.y, h.target.y + CORE_RADIUS, eased),
				lerp(h.start.z, h.target.z, eased));
		updateVisual(h, h.center);
		h.level.sendParticles(ParticleTypes.FLAME, h.center.x, h.center.y + CORE_RADIUS, h.center.z, 6, 2.0, 2.0, 2.0, 0.05);
		h.level.sendParticles(ParticleTypes.LARGE_SMOKE, h.center.x, h.center.y + CORE_RADIUS, h.center.z, 4, 2.0, 2.0, 2.0, 0.05);

		if (t >= 1.0) {
			impact(h);
			h.phase = PH_ACTIVE;
			h.phaseAge = 0;
		}
	}

	private static void impact(Hole h) {
		Vec3 t = h.target;
		h.impactAge = h.age;
		h.center = new Vec3(t.x, t.y + CORE_RADIUS, t.z);
		updateVisual(h, h.center);

		int cx = (int) Math.floor(t.x);
		int cz = (int) Math.floor(t.z);
		int R = (int) Math.ceil(CRATER_MAX);
		for (int chx = (cx - R) >> 4; chx <= (cx + R) >> 4; chx++) {
			for (int chz = (cz - R) >> 4; chz <= (cz + R) >> 4; chz++) {
				h.level.setChunkForced(chx, chz, true);
			}
		}

		h.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, t.x, t.y + 1, t.z, 4, 3.0, 1.5, 3.0, 0.0);
		h.level.sendParticles(ParticleTypes.LARGE_SMOKE, t.x, t.y + 2, t.z, 220, 6.0, 2.5, 6.0, 0.1);
		h.level.sendParticles(ParticleTypes.FLAME, t.x, t.y + 1, t.z, 200, 6.0, 1.0, 6.0, 0.2);
		h.level.playSound(null, t.x, t.y, t.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 8.0f, 0.6f);
	}

	// Sucking phase: crater grows, blocks are pulled in, then the hole waits until nothing is left
	private static void active(Hole h) {
		updateVisual(h, h.center);
		growCrater(h);

		if (h.phaseAge < SPAWN_TICKS) {
			pickUpBlocks(h);
		}
		disk(h);
		spiralFlow(h);
		jets(h);
		lensArc(h);
		hum(h);
		pullPieces(h);

		boolean empty = h.pieces.isEmpty();
		if (h.phaseAge >= SPAWN_TICKS && (empty || h.phaseAge >= SPAWN_TICKS + 1200)) {
			h.pieces.clear();
			h.phase = PH_SHRINK;
			h.phaseAge = 0;
			h.level.playSound(null, h.center.x, h.center.y, h.center.z,
					SoundEvents.BEACON_DEACTIVATE, SoundSource.BLOCKS, 6.0f, 0.5f);
		}
	}

	// The hole gets smaller and smaller before exploding
	private static void shrink(Hole h) {
		double t = Math.min(1.0, h.phaseAge / (double) SHRINK_TICKS);
		h.scale = 1.0 - 0.8 * t;
		updateVisual(h, h.center);
		disk(h);
		jets(h);
		hum(h);
		h.level.sendParticles(ParticleTypes.PORTAL, h.center.x, h.center.y, h.center.z, 12, 1.5, 1.5, 1.5, 0.3);

		if (t >= 1.0) {
			// The black hole disappears right at the explosion
			for (Display.ItemDisplay d : h.displays) d.discard();
			h.displaysGone = true;
			h.phase = PH_BOOM;
			h.phaseAge = 0;
			h.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, h.center.x, h.center.y, h.center.z, 6, 6.0, 3.0, 6.0, 0.0);
			h.level.sendParticles(ParticleTypes.LARGE_SMOKE, h.center.x, h.center.y + 3, h.center.z, 400, 15.0, 4.0, 15.0, 0.1);
			h.level.playSound(null, h.center.x, h.center.y, h.center.z,
					SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 10.0f, 0.4f);
			int R = (int) Math.ceil(BOOM_RADIUS);
			int cx = (int) Math.floor(h.target.x);
			int cz = (int) Math.floor(h.target.z);
			for (int chx = (cx - R) >> 4; chx <= (cx + R) >> 4; chx++) {
				for (int chz = (cz - R) >> 4; chz <= (cz + R) >> 4; chz++) {
					h.level.setChunkForced(chx, chz, true);
				}
			}
		}
	}

	// Shockwave: a ring of destruction moving out from the center up to BOOM_RADIUS
	private static void boom(Hole h) {
		Vec3 t = h.target;
		double prev = h.boomR;
		double next = Math.min(BOOM_RADIUS, BOOM_RADIUS * ((h.phaseAge) / (double) BOOM_TICKS));
		h.boomR = next;

		int cx = (int) Math.floor(t.x);
		int cz = (int) Math.floor(t.z);
		int base = (int) Math.floor(t.y);
		int R = (int) Math.ceil(next);
		RandomSource r = h.random;

		int minY = h.level.getMinBuildHeight();
		int maxY = h.level.getMaxBuildHeight();
		int topY = Math.min(maxY, base + 80);

		for (int dx = -R; dx <= R; dx++) {
			for (int dz = -R; dz <= R; dz++) {
				double rr = Math.sqrt(dx * dx + dz * dz);
				if (rr < prev || rr >= next) continue;
				// The whole column, from the top of the world down to the bottom (bedrock included)
				for (int y = topY; y >= minY; y--) {
					BlockPos p = new BlockPos(cx + dx, y, cz + dz);
					BlockState s = h.level.getBlockState(p);
					if (s.isAir()) continue;
					if (r.nextInt(20) == 0) {
						h.level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, s),
								p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 1, 0, 0, 0, 1.2);
					}
					h.level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
				}
			}
		}

		// Visual front of the wave, and effects along the ring
		int steps = 24;
		for (int i = 0; i < steps; i++) {
			double ang = i * Math.PI * 2.0 / steps;
			double x = t.x + Math.cos(ang) * next;
			double z = t.z + Math.sin(ang) * next;
			if (h.phaseAge % 4 == 0) {
				h.level.sendParticles(ParticleTypes.EXPLOSION, x, t.y + 2, z, 1, 0, 0, 0, 0);
				h.level.sendParticles(ParticleTypes.LARGE_SMOKE, x, t.y + 4, z, 4, 2.0, 2.0, 2.0, 0.05);
			}
		}
		if (h.phaseAge % 20 == 0) {
			h.level.playSound(null, t.x, t.y, t.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 9.0f,
					0.5f + r.nextFloat() * 0.3f);
		}

		if (next >= BOOM_RADIUS) {
			for (int chx = (cx - R) >> 4; chx <= (cx + R) >> 4; chx++) {
				for (int chz = (cz - R) >> 4; chz <= (cz + R) >> 4; chz++) {
					h.level.setChunkForced(chx, chz, false);
				}
			}
			h.phase = PH_DONE;
		}
	}

	// Round crater: digs outward a little each tick, deepest in the middle
	private static void growCrater(Hole h) {
		if (h.craterR >= CRATER_MAX) return;
		double prev = h.craterR;
		double next = Math.min(CRATER_MAX, prev + CRATER_MAX / CRATER_TICKS * 1.2);
		h.craterR = next;

		Vec3 t = h.target;
		int cx = (int) Math.floor(t.x);
		int cz = (int) Math.floor(t.z);
		int base = (int) Math.floor(t.y);
		int R = (int) Math.ceil(next);

		for (int dx = -R; dx <= R; dx++) {
			for (int dz = -R; dz <= R; dz++) {
				double r = Math.sqrt(dx * dx + dz * dz);
				if (r < prev || r >= next) continue;
				double f = r / CRATER_MAX;
				int depth = (int) Math.round(CRATER_DEPTH * (1.0 - f * f));
				for (int dy = 1; dy >= -depth; dy--) {
					BlockPos p = new BlockPos(cx + dx, base + dy, cz + dz);
					BlockState s = h.level.getBlockState(p);
					if (s.isAir() || s.getDestroySpeed(h.level, p) < 0) continue;
					h.level.removeBlock(p, false);
				}
			}
		}
	}

	// Real blocks around the hole (ground, trees, houses, anything above it) are removed from the
	// world and become flying blocks that fly into the hole and disappear.
	private static void pickUpBlocks(Hole h) {
		RandomSource r = h.random;
		int baseY = (int) Math.floor(h.target.y);
		int topY = baseY + SCAN_UP;
		int bottomY = baseY - SCAN_DOWN;

		for (int i = 0; i < PICKUPS_PER_TICK; i++) {
			double ang = r.nextDouble() * Math.PI * 2.0;
			double rad = r.nextDouble() * SUCK_RADIUS;
			int x = (int) Math.floor(h.target.x + Math.cos(ang) * rad);
			int z = (int) Math.floor(h.target.z + Math.sin(ang) * rad);

			// Look from the top of the column down: the first solid block is taken
			for (int y = topY; y >= bottomY; y--) {
				BlockPos p = new BlockPos(x, y, z);
				BlockState s = h.level.getBlockState(p);
				if (s.isAir()) continue;
				if (s.getDestroySpeed(h.level, p) < 0) break;
				h.level.removeBlock(p, false);
				h.pieces.add(new Piece(x + 0.5, y + 0.5, z + 0.5, s));
				break;
			}
		}
	}

	// Disk: a spinning ring of particles around the hole
	private static void disk(Hole h) {
		RandomSource r = h.random;
		for (int i = 0; i < 40; i++) {
			double rad = DISK_INNER + r.nextDouble() * (DISK_OUTER - DISK_INNER);
			double speed = 0.12 / Math.sqrt(rad);
			double ang = h.age * speed + r.nextDouble() * Math.PI * 2.0;
			double x = h.center.x + Math.cos(ang) * rad;
			double z = h.center.z + Math.sin(ang) * rad;
			double y = h.center.y + (r.nextDouble() - 0.5) * 0.8;
			double t = (rad - DISK_INNER) / (DISK_OUTER - DISK_INNER);
			int color = t < 0.4 ? 0xFFF2B3 : (t < 0.75 ? 0xFF8A2A : 0xB8360C);
			Vec3 eye = h.player.getEyePosition();
			double viewAng = Math.atan2(eye.z - h.center.z, eye.x - h.center.x);
			double approach = Math.cos(ang - viewAng);
			boolean bright = approach > 0 ? r.nextDouble() < 0.75 : r.nextDouble() < 0.25;
			if (bright) color = 0xFFFFFF;
			h.level.sendParticles(dust(color, 1.6f), x, y, z, 1, 0, 0, 0, 0);
		}
	}


	// Material spirals inward from the outer disk toward the core
	private static void spiralFlow(Hole h) {
		for (int i = 0; i < 6; i++) {
			double phase = ((h.age * 0.6 + i * 10.0) % 60.0) / 60.0;
			double rad = DISK_OUTER + 6.0 - phase * (DISK_OUTER + 6.0 - CORE_RADIUS);
			double ang = h.age * 0.12 + i * Math.PI / 3.0 + phase * 4.0;
			double x = h.center.x + Math.cos(ang) * rad;
			double z = h.center.z + Math.sin(ang) * rad;
			h.level.sendParticles(ParticleTypes.END_ROD, x, h.center.y + (0.5 - phase) * 2.0, z, 1, 0, 0, 0, 0);
		}
	}

	// Polar jets: light columns going up and down from the poles of the hole
	private static void jets(Hole h) {
		RandomSource r = h.random;
		for (int k = 1; k <= 30; k++) {
			double dy = CORE_RADIUS + k * 1.2;
			double jx = (r.nextDouble() - 0.5) * 0.4;
			double jz = (r.nextDouble() - 0.5) * 0.4;
			if (k % 3 == 0) {
				h.level.sendParticles(ParticleTypes.END_ROD, h.center.x + jx, h.center.y + dy, h.center.z + jz, 1, 0, 0, 0, 0);
				h.level.sendParticles(ParticleTypes.END_ROD, h.center.x + jx, h.center.y - dy, h.center.z + jz, 1, 0, 0, 0, 0);
			}
		}
	}

	// A bent light arc over the top and bottom of the core (rough lensing)
	private static void lensArc(Hole h) {
		for (int i = 0; i <= 16; i++) {
			double a = Math.PI * i / 16.0;
			double rad = CORE_RADIUS + 1.5;
			double x = h.center.x + Math.cos(a) * rad;
			double y = h.center.y + Math.sin(a) * rad * 0.35 + 0.0;
			double z = h.center.z;
			h.level.sendParticles(dust(0xBFE0FF, 1.1f), x, y, z, 1, 0, 0, 0, 0);
			h.level.sendParticles(dust(0xBFE0FF, 1.1f), x, h.center.y - Math.sin(a) * rad * 0.35, z, 1, 0, 0, 0, 0);
		}
	}

	// Low hum that gets higher as the hole gets stronger
	private static void hum(Hole h) {
		if (h.age % 40 != 0) return;
		float pitch = 0.5f + (float) Math.min(1.0, h.phaseAge / 600.0) * 0.6f;
		h.level.playSound(null, h.center.x, h.center.y, h.center.z,
				SoundEvents.BEACON_AMBIENT, SoundSource.BLOCKS, 2.0f, pitch);
	}

	// Each piece is pulled toward the center, faster as it gets closer; inside the hole it is gone
	private static void pullPieces(Hole h) {
		Iterator<Piece> it = h.pieces.iterator();
		while (it.hasNext()) {
			Piece p = it.next();
			double dx = h.center.x - p.x;
			double dy = h.center.y - p.y;
			double dz = h.center.z - p.z;
			double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

			if (dist < CORE_RADIUS * h.scale + 1.0) {
				h.level.sendParticles(ParticleTypes.EXPLOSION, p.x, p.y, p.z, 1, 0, 0, 0, 0);
				it.remove();
				continue;
			}

			double accel = PULL / (dist * 0.05 + 1.0);
			p.vx += dx / dist * accel;
			p.vy += dy / dist * accel;
			p.vz += dz / dist * accel;
			p.vx *= 0.99;
			p.vy *= 0.99;
			p.vz *= 0.99;
			p.x += p.vx;
			p.y += p.vy;
			p.z += p.vz;

			h.level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, p.state),
					p.x, p.y, p.z, 1, 0, 0, 0, 0);
		}
	}

	// 1.21.1 takes the color as a vector: convert a 0xRRGGBB int
	private static DustParticleOptions dust(int rgb, float scale) {
		return new DustParticleOptions(new Vector3f(
				((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f), scale);
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}
}
