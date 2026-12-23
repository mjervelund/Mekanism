package mekanism.common.tile.transmitter;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/// Moves the items in transit through the logistical transporters of one chunk. A stack only stays in a transporter for a few ticks, so a ticker of its own for each
/// transporter would have to be added to and removed from the level's list with every step of every stack, which costs more than moving the stack. Transporters that
/// have more to do than moving their items (see [TileEntityTransmitter#needsTicking()]) use their own ticker instead of this one.
///
/// This is a regular entry of the level's list of tickers, so the items move under the same conditions (chunk is ticking, game is not frozen) as with a ticker for each
/// transporter. Only used on the server thread.
public final class TransitTicker implements TickingBlockEntity {

    /// How long a ticker without any items stays in the level's list. Most of the time there will be other items soon.
    private static final int KEEP_EMPTY_TICKS = 5 * SharedConstants.TICKS_PER_SECOND;
    private static final Map<LevelChunk, TransitTicker> TICKERS = new Reference2ObjectOpenHashMap<>();

    private final ServerLevel level;
    private final LevelChunk chunk;
    private final BlockPos pos;
    private final String type;
    /// Transporters that have items in transit, in the order they got them. Removed ones are replaced by `null` until the end of the tick.
    private final List<@Nullable TileEntityLogisticalTransporterBase> transporters = new ArrayList<>();
    private int count;
    private long emptySince;
    private boolean removed;

    private TransitTicker(ServerLevel level, LevelChunk chunk, TileEntityLogisticalTransporterBase first) {
        this.level = level;
        this.chunk = chunk;
        this.pos = first.getBlockPos();
        this.type = String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(first.getType()));
    }

    /// {@return the ticker for the given chunk, which is in the level's list of tickers}
    static TransitTicker get(ServerLevel level, LevelChunk chunk, TileEntityLogisticalTransporterBase transporter) {
        TransitTicker ticker = TICKERS.get(chunk);
        if (ticker == null) {
            ticker = new TransitTicker(level, chunk, transporter);
            ticker.emptySince = level.getGameTime();
            TICKERS.put(chunk, ticker);
            level.addBlockEntityTicker(ticker);
        }
        return ticker;
    }

    public static void reset() {
        TICKERS.clear();
    }

    /// Adds a transporter that is not in here yet. When this is called by a tick of this ticker, the transporter gets its first tick in the next one.
    void add(TileEntityLogisticalTransporterBase transporter) {
        transporters.add(transporter);
        count++;
    }

    /// Removes a transporter that is in here.
    void remove(TileEntityLogisticalTransporterBase transporter) {
        remove(transporters.lastIndexOf(transporter));
    }

    private void remove(int index) {
        transporters.set(index, null);
        count--;
        if (count == 0) {
            emptySince = level.getGameTime();
        }
    }

    @Override
    public void tick() {
        if (count == 0 || !chunk.isTicking(pos)) {
            return;
        }
        for (int i = 0, size = transporters.size(); i < size; i++) {
            TileEntityLogisticalTransporterBase transporter = transporters.get(i);
            if (transporter != null) {
                try {
                    if (!transporter.tickTransit(level) && transporters.get(i) == transporter) {
                        remove(i);
                        transporter.leftTransitTicker();
                    }
                } catch (Throwable t) {
                    CrashReport report = CrashReport.forThrowable(t, "Moving items through logistical transporter");
                    transporter.fillCrashReportCategory(report.addCategory("Block entity being ticked"));
                    throw new ReportedException(report);
                }
            }
        }
        if (count < transporters.size()) {
            transporters.removeIf(Objects::isNull);
        }
    }

    /// {@return `true` if this is no longer in the level's list of tickers, or about to be dropped from it}
    @Override
    public boolean isRemoved() {
        if (!removed && count == 0 && level.getGameTime() - emptySince > KEEP_EMPTY_TICKS) {
            removed = true;
            TICKERS.remove(chunk, this);
        }
        return removed;
    }

    @Override
    public BlockPos getPos() {
        return pos;
    }

    @Override
    public String getType() {
        return type;
    }
}
