package io.github.vaspyyy.guildmark.wonder

import net.minecraft.core.BlockPos
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Deterministic parametric blueprints for Era V World-Wonders (Slice 6).
 *
 * Each blueprint builds strictly bottom-to-top around the Wonder Plinth at `(0, 0, 0)`
 * (leaving the Plinth itself untouched) and produces a monumental silhouette visible
 * across thousands of blocks in Distant Horizons.
 */
object WonderBlueprints {
    data class Step(val offset: BlockPos, val state: BlockState)

    private val cache = HashMap<WonderKind, List<Step>>()

    fun stepsFor(kind: WonderKind): List<Step> = cache.getOrPut(kind) {
        val raw = when (kind) {
            WonderKind.CELESTIAL_HARVESTER -> buildCelestialHarvester()
            WonderKind.FLOATING_CITADEL -> buildFloatingCitadel()
            WonderKind.RIFT_ENGINE -> buildRiftEngine()
        }
        // Keep the Wonder Plinth at (0, 0, 0) intact and sort cleanly bottom-to-top
        val dedup = LinkedHashMap<BlockPos, BlockState>()
        for (s in raw) {
            if (s.offset == BlockPos.ZERO) continue
            dedup[s.offset] = s.state
        }
        dedup.entries
            .sortedWith(compareBy<Map.Entry<BlockPos, BlockState>>({ it.key.y }, { it.key.x * it.key.x + it.key.z * it.key.z }, { it.key.x }, { it.key.z }))
            .map { Step(it.key, it.value) }
    }

    /**
     * 52-block-tall gilded obsidian & quartz horizon spire with 3 cantilevered halo rings
     * and a blazing solar-aether beacon crown.
     */
    private fun buildCelestialHarvester(): List<Step> {
        val out = ArrayList<Step>()
        val deepslate = Blocks.POLISHED_DEEPSLATE.defaultBlockState()
        val gilded = Blocks.GILDED_BLACKSTONE.defaultBlockState()
        val quartz = Blocks.QUARTZ_BLOCK.defaultBlockState()
        val gold = Blocks.GOLD_BLOCK.defaultBlockState()
        val amethyst = Blocks.AMETHYST_BLOCK.defaultBlockState()
        val lantern = Blocks.SEA_LANTERN.defaultBlockState()
        val rod = Blocks.END_ROD.defaultBlockState()
        val glass = Blocks.STAINED_GLASS.pick(DyeColor.PURPLE).defaultBlockState()
        val beacon = Blocks.BEACON.defaultBlockState()

        // Stepped monumental base (y = 0..3)
        for (y in 0..3) {
            val r = 7 - y
            for (x in -r..r) for (z in -r..r) {
                val dist = hypot(x.toDouble(), z.toDouble())
                if (dist <= r + 0.35) {
                    val rim = dist >= r - 0.85
                    val state = when {
                        rim && (abs(x) == abs(z) || x == 0 || z == 0) -> gold
                        rim -> gilded
                        y == 3 && dist <= 2.5 -> quartz
                        else -> deepslate
                    }
                    out.add(Step(BlockPos(x, y, z), state))
                }
            }
        }

        // Four corner buttress ribs rising to y = 20
        for (y in 4..20) {
            val spread = (6 - (y - 4) / 4).coerceAtLeast(2)
            for ((dx, dz) in listOf(spread to 0, -spread to 0, 0 to spread, 0 to -spread)) {
                out.add(Step(BlockPos(dx, y, dz), if (y % 4 == 0) gold else gilded))
            }
        }

        // Main tapered spire shaft (y = 4..48)
        for (y in 4..48) {
            val radius = when {
                y < 16 -> 3
                y < 32 -> 2
                else -> 1
            }
            for (x in -radius..radius) for (z in -radius..radius) {
                val m = abs(x) + abs(z)
                if (m > radius + 1) continue
                val state = when {
                    x == 0 && z == 0 -> if (y % 3 == 0) lantern else amethyst
                    abs(x) == radius && abs(z) == radius -> gold
                    m == radius + 1 -> quartz
                    x == 0 || z == 0 -> if (y % 2 == 0) glass else quartz
                    else -> deepslate
                }
                out.add(Step(BlockPos(x, y, z), state))
            }
        }

        // Three radiant cantilevered halo rings visible from kilometers away
        val halos = listOf(18 to 8, 32 to 6, 44 to 5)
        for ((hy, hr) in halos) {
            for (x in -hr..hr) for (z in -hr..hr) {
                val d = hypot(x.toDouble(), z.toDouble())
                if (d in (hr - 0.85)..(hr + 0.45)) {
                    val state = if ((x + z) % 3 == 0) lantern else gold
                    out.add(Step(BlockPos(x, hy, z), state))
                }
            }
            // Cardinal spokes linking spire to ring
            for (s in 2 until hr) {
                out.add(Step(BlockPos(s, hy, 0), rod))
                out.add(Step(BlockPos(-s, hy, 0), rod))
                out.add(Step(BlockPos(0, hy, s), rod))
                out.add(Step(BlockPos(0, hy, -s), rod))
            }
        }

        // Solar-Aether Crown & Beacon (y = 49..53)
        for (x in -1..1) for (z in -1..1) {
            out.add(Step(BlockPos(x, 49, z), gold))
        }
        out.add(Step(BlockPos(0, 50, 0), beacon))
        for ((dx, dz) in listOf(2 to 0, -2 to 0, 0 to 2, 0 to -2)) {
            out.add(Step(BlockPos(dx, 50, dz), rod))
            out.add(Step(BlockPos(dx, 51, dz), lantern))
        }
        out.add(Step(BlockPos(0, 52, 0), rod))
        out.add(Step(BlockPos(0, 53, 0), gold))
        return out
    }

    /**
     * Imperial Sky-Citadel suspended 35 blocks above the Wonder Plinth on four glowing
     * Ley-tether chains, with a crystal keel, white calcite battlements, and central golden spire.
     */
    private fun buildFloatingCitadel(): List<Step> {
        val out = ArrayList<Step>()
        val deepslate = Blocks.POLISHED_DEEPSLATE.defaultBlockState()
        val calcite = Blocks.CALCITE.defaultBlockState()
        val quartz = Blocks.QUARTZ_BLOCK.defaultBlockState()
        val gold = Blocks.GOLD_BLOCK.defaultBlockState()
        val amethyst = Blocks.AMETHYST_BLOCK.defaultBlockState()
        val lantern = Blocks.SEA_LANTERN.defaultBlockState()
        val rod = Blocks.END_ROD.defaultBlockState()
        val chain = Blocks.IRON_CHAIN.defaultBlockState()
        val beacon = Blocks.BEACON.defaultBlockState()

        // 4 Ground Anchor Obelisks + Glowing Ley-Tether Chains up to y = 34
        val anchors = listOf(6 to 6, -6 to 6, 6 to -6, -6 to -6)
        for ((ax, az) in anchors) {
            for (y in 0..4) {
                out.add(Step(BlockPos(ax, y, az), if (y == 4) lantern else deepslate))
            }
            for (y in 5..33) {
                out.add(Step(BlockPos(ax, y, az), if (y % 6 == 0) rod else chain))
            }
        }

        // Sculpted floating crystalline keel (y = 26..34)
        for (y in 26..34) {
            val r = (y - 25).coerceAtMost(9)
            for (x in -r..r) for (z in -r..r) {
                val d = hypot(x.toDouble(), z.toDouble())
                if (d <= r + 0.25) {
                    val state = when {
                        y == 26 -> lantern
                        d >= r - 0.9 && y % 2 == 0 -> gold
                        abs(x) <= 1 && abs(z) <= 1 -> amethyst
                        else -> deepslate
                    }
                    out.add(Step(BlockPos(x, y, z), state))
                }
            }
        }

        // Grand Citadel Courtyard Deck (y = 35)
        for (x in -9..9) for (z in -9..9) {
            val d = hypot(x.toDouble(), z.toDouble())
            if (d <= 9.35) {
                val state = when {
                    d >= 8.4 -> gold
                    x == 0 || z == 0 -> quartz
                    else -> calcite
                }
                out.add(Step(BlockPos(x, 35, z), state))
            }
        }

        // Crenellated White Fortress Curtain Wall (y = 36..41)
        for (y in 36..41) {
            for (x in -8..8) for (z in -8..8) {
                val onEdge = abs(x) == 8 || abs(z) == 8
                if (!onEdge) continue
                if (y == 41 && (x + z) % 2 != 0) continue
                // Open cardinal airship gates at y=36..38
                if (y in 36..38 && (abs(x) <= 1 || abs(z) <= 1)) continue
                out.add(Step(BlockPos(x, y, z), if (y == 40) gold else calcite))
            }
        }

        // 4 Corner Citadel Watchtowers (y = 36..46)
        for ((tx, tz) in listOf(7 to 7, -7 to 7, 7 to -7, -7 to -7)) {
            for (y in 36..45) {
                for (dx in -1..1) for (dz in -1..1) {
                    val corner = abs(dx) == 1 && abs(dz) == 1
                    val state = when {
                        y == 45 && dx == 0 && dz == 0 -> lantern
                        y == 44 -> gold
                        corner -> quartz
                        else -> calcite
                    }
                    out.add(Step(BlockPos(tx + dx, y, tz + dz), state))
                }
            }
            out.add(Step(BlockPos(tx, 46, tz), rod))
        }

        // Central Sovereign Spire & Crown Beacon (y = 36..54)
        for (y in 36..51) {
            val r = if (y < 43) 3 else if (y < 48) 2 else 1
            for (x in -r..r) for (z in -r..r) {
                if (abs(x) + abs(z) > r + 1) continue
                val state = when {
                    x == 0 && z == 0 -> lantern
                    abs(x) == r && abs(z) == r -> gold
                    else -> quartz
                }
                out.add(Step(BlockPos(x, y, z), state))
            }
        }
        for (x in -1..1) for (z in -1..1) out.add(Step(BlockPos(x, 52, z), gold))
        out.add(Step(BlockPos(0, 53, 0), beacon))
        out.add(Step(BlockPos(0, 54, 0), rod))
        return out
    }

    /**
     * Colossal 34-block-tall vertical concentric Dimensional Rift-Engine portal ring
     * with crying obsidian, gilded blackstone, amethyst inner conduit, and suspended core.
     */
    private fun buildRiftEngine(): List<Step> {
        val out = ArrayList<Step>()
        val deepslate = Blocks.POLISHED_DEEPSLATE.defaultBlockState()
        val obsidian = Blocks.CRYING_OBSIDIAN.defaultBlockState()
        val gilded = Blocks.GILDED_BLACKSTONE.defaultBlockState()
        val gold = Blocks.GOLD_BLOCK.defaultBlockState()
        val amethyst = Blocks.AMETHYST_BLOCK.defaultBlockState()
        val lantern = Blocks.SEA_LANTERN.defaultBlockState()
        val purpur = Blocks.PURPUR_BLOCK.defaultBlockState()
        val glass = Blocks.STAINED_GLASS.pick(DyeColor.MAGENTA).defaultBlockState()
        val rod = Blocks.END_ROD.defaultBlockState()
        val beacon = Blocks.BEACON.defaultBlockState()

        // Heavy rectangular foundation dais (y = 0..3)
        for (y in 0..3) {
            val rx = 14 - y
            val rz = 6 - y / 2
            for (x in -rx..rx) for (z in -rz..rz) {
                val rim = abs(x) == rx || abs(z) == rz
                out.add(Step(BlockPos(x, y, z), if (rim) gilded else deepslate))
            }
        }

        // Giant vertical outer ring (XY plane centered at y = 18, radius = 14)
        val cy = 18
        for (y in 4..33) {
            for (x in -15..15) {
                val d = hypot(x.toDouble(), (y - cy).toDouble())
                if (d in 12.6..14.6) {
                    for (z in -1..1) {
                        val state = when {
                            z == 0 && (abs(x) == 0 || y == cy) -> lantern
                            abs(z) == 1 && (x + y) % 4 == 0 -> gold
                            d > 13.8 -> obsidian
                            else -> gilded
                        }
                        out.add(Step(BlockPos(x, y, z), state))
                    }
                } else if (d in 9.2..10.6) {
                    // Inner counter-rotating amethyst/lantern containment ring
                    val state = if ((x + y) % 3 == 0) lantern else amethyst
                    out.add(Step(BlockPos(x, y, 0), state))
                } else if (d < 9.2 && (abs(x) % 3 == 0 && abs(y - cy) % 3 == 0)) {
                    // Translucent dimensional shimmer web inside ring
                    out.add(Step(BlockPos(x, y, 0), glass))
                }
            }
        }

        // Four orthogonal stabilizer pylons anchoring the outer ring front & back
        for (zSign in listOf(-1, 1)) {
            for (step in 2..5) {
                val py = 4 + (step - 2) * 2
                out.add(Step(BlockPos(-8, py, zSign * step), gilded))
                out.add(Step(BlockPos(8, py, zSign * step), gilded))
                if (step == 5) {
                    out.add(Step(BlockPos(-8, py + 1, zSign * step), rod))
                    out.add(Step(BlockPos(8, py + 1, zSign * step), rod))
                }
            }
        }

        // Suspended Dimensional Core at (0, 18, 0)
        for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
            val state = when {
                dx == 0 && dy == 0 && dz == 0 -> beacon
                abs(dx) + abs(dy) + abs(dz) == 1 -> lantern
                else -> purpur
            }
            out.add(Step(BlockPos(dx, cy + dy, dz), state))
        }
        // Top capstone spike visible on the horizon
        out.add(Step(BlockPos(0, 34, 0), gold))
        out.add(Step(BlockPos(0, 35, 0), rod))
        out.add(Step(BlockPos(0, 36, 0), lantern))
        return out
    }
}
