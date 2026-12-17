package dev.orevision;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Durchsucht die Umgebung Chunk-Abschnitt für Chunk-Abschnitt (16x16x16).
 * Die Arbeit wird auf mehrere Ticks verteilt, damit auch große Radien nicht ruckeln.
 * Abschnitte ohne passendes Erz werden über die Block-Palette sofort übersprungen.
 */
final class OreScanner {
	/** So viele Abschnitte werden pro Tick Block für Block durchsucht. */
	private static final int HEAVY_SECTIONS_PER_TICK = 40;
	/** So viele Abschnitte werden pro Tick höchstens angeschaut (inkl. übersprungener). */
	private static final int MAX_SECTIONS_PER_TICK = 600;

	record Found(BlockPos pos, OreType type, double distSq) { }

	private int[] taskX = new int[0];
	private int[] taskZ = new int[0];
	private int[] taskSection = new int[0];
	private int taskCount;
	private int next;
	private BlockPos center;
	private int radius;
	private List<Found> partial;
	private boolean running;

	boolean isRunning() {
		return running;
	}

	void cancel() {
		running = false;
		partial = null;
	}

	void start(ClientLevel level, BlockPos center, int radius) {
		this.center = center.immutable();
		this.radius = radius;
		this.partial = new ArrayList<>();
		this.next = 0;
		this.taskCount = 0;

		int minY = Math.max(level.getMinY(), center.getY() - radius);
		int maxY = Math.min(level.getMaxY(), center.getY() + radius);
		int minSection = level.getSectionIndex(minY);
		int maxSection = level.getSectionIndex(maxY);

		int minCx = (center.getX() - radius) >> 4;
		int maxCx = (center.getX() + radius) >> 4;
		int minCz = (center.getZ() - radius) >> 4;
		int maxCz = (center.getZ() + radius) >> 4;

		int sectionsPerChunk = maxSection - minSection + 1;
		int capacity = (maxCx - minCx + 1) * (maxCz - minCz + 1) * Math.max(1, sectionsPerChunk);
		ensureCapacity(capacity);

		long r2 = (long) radius * radius;

		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				// nächster Punkt des Chunks zur Mitte – liegt der Chunk überhaupt im Radius?
				long dx = distToRange(center.getX(), cx << 4, (cx << 4) + 15);
				long dz = distToRange(center.getZ(), cz << 4, (cz << 4) + 15);

				if (dx * dx + dz * dz > r2) {
					continue;
				}

				for (int s = minSection; s <= maxSection; s++) {
					taskX[taskCount] = cx;
					taskZ[taskCount] = cz;
					taskSection[taskCount] = s;
					taskCount++;
				}
			}
		}

		running = true;
	}

	/** Arbeitet ein Stück weiter. Gibt das fertige Ergebnis zurück, sonst null. */
	List<Found> step(ClientLevel level, int maxBoxes) {
		if (!running) {
			return null;
		}

		int heavy = 0;
		int looked = 0;

		while (next < taskCount && heavy < HEAVY_SECTIONS_PER_TICK && looked < MAX_SECTIONS_PER_TICK) {
			int i = next++;
			looked++;

			int cx = taskX[i];
			int cz = taskZ[i];

			if (!level.hasChunk(cx, cz)) {
				continue;
			}

			LevelChunk chunk = level.getChunk(cx, cz);
			LevelChunkSection section = chunk.getSection(taskSection[i]);

			if (section == null || section.hasOnlyAir()) {
				continue;
			}

			// Schneller Check über die Palette: kommt hier überhaupt ein gesuchtes Erz vor?
			if (!section.maybeHas(state -> OreType.match(state) != null)) {
				continue;
			}

			heavy++;
			scanSection(level, section, cx, cz, taskSection[i]);
		}

		if (next < taskCount) {
			return null;
		}

		running = false;
		List<Found> result = partial;
		partial = null;
		result.sort(Comparator.comparingDouble(Found::distSq));

		if (result.size() > maxBoxes) {
			result = new ArrayList<>(result.subList(0, maxBoxes));
		}

		return result;
	}

	private void scanSection(ClientLevel level, LevelChunkSection section, int cx, int cz, int sectionIndex) {
		int baseX = cx << 4;
		int baseZ = cz << 4;
		int baseY = level.getSectionYFromSectionIndex(sectionIndex) << 4;
		long r2 = (long) radius * radius;

		for (int ly = 0; ly < 16; ly++) {
			int y = baseY + ly;
			long dy = y - center.getY();

			for (int lz = 0; lz < 16; lz++) {
				int z = baseZ + lz;
				long dz = z - center.getZ();

				for (int lx = 0; lx < 16; lx++) {
					int x = baseX + lx;
					long dx = x - center.getX();
					long d2 = dx * dx + dy * dy + dz * dz;

					if (d2 > r2) {
						continue;
					}

					BlockState state = section.getBlockState(lx, ly, lz);

					if (state.isAir()) {
						continue;
					}

					OreType type = OreType.match(state);

					if (type != null) {
						partial.add(new Found(new BlockPos(x, y, z), type, d2));
					}
				}
			}
		}
	}

	private void ensureCapacity(int capacity) {
		if (taskX.length < capacity) {
			taskX = new int[capacity];
			taskZ = new int[capacity];
			taskSection = new int[capacity];
		}
	}

	private static long distToRange(int value, int min, int max) {
		if (value < min) {
			return min - value;
		}

		if (value > max) {
			return value - max;
		}

		return 0;
	}
}
