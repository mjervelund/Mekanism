package mekanism.common.tile.transmitter;

import mekanism.common.capabilities.Capabilities;
import mekanism.common.capabilities.item.TransporterCapabilityResolver;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import mekanism.common.content.transporter.TransporterStack;
import mekanism.common.lib.transaction.TransactionHelper;
import mekanism.common.lib.transmitter.ConnectionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

public abstract class TileEntityLogisticalTransporterBase extends TileEntityTransmitter {

    /// The ticker that currently moves our items, `null` if there are none or if our own ticker does it.
    @Nullable
    private TransitTicker transitTicker;
    /// The last ticker that moved our items, saves looking it up again.
    @Nullable
    private TransitTicker lastTransitTicker;

    protected TileEntityLogisticalTransporterBase(Holder<Block> blockProvider, BlockPos pos, BlockState state) {
        super(blockProvider, pos, state);
        addCapabilityResolver(new TransporterCapabilityResolver(getTransmitter()));
    }

    @Override
    protected abstract LogisticalTransporterBase createTransmitter(Holder<Block> blockProvider);

    @Override
    public LogisticalTransporterBase getTransmitter() {
        return (LogisticalTransporterBase) super.getTransmitter();
    }

    public static void tickClient(Level level, BlockPos pos, BlockState state, TileEntityLogisticalTransporterBase transmitter) {
        transmitter.getTransmitter().onUpdateClient();
    }

    @Override
    public void onUpdateServer(ServerLevel level) {
        super.onUpdateServer(level);
        getTransmitter().onUpdateServer(level);
    }

    /// Called when items were added to this transporter, so that they get moved. Does nothing if this transporter has its own ticker at the moment.
    public void onTransitAdded() {
        if (transitTicker == null && isTickerRemoved() && !isRemoved() && level instanceof ServerLevel serverLevel) {
            TransitTicker ticker = lastTransitTicker;
            if (ticker == null || ticker.isRemoved()) {
                LevelChunk chunk = getTickingChunk(serverLevel);
                if (chunk == null) {
                    //Should not be possible, let our own ticker handle it whenever the chunk adds it back
                    return;
                }
                ticker = TransitTicker.get(serverLevel, chunk, this);
                lastTransitTicker = ticker;
            }
            transitTicker = ticker;
            ticker.add(this);
        }
    }

    /// Moves the items in transit, called by the ticker of our chunk.
    ///
    /// @return `false` if that ticker has nothing to do for this transporter anymore
    boolean tickTransit(ServerLevel level) {
        if (!isTickerRemoved()) {
            //We have our own ticker again, for example because a side was set to pull
            return false;
        }
        LogisticalTransporterBase transporter = getTransmitter();
        transporter.updateTransit(level);
        return transporter.hasTransit();
    }

    void leftTransitTicker() {
        transitTicker = null;
        if (getTransmitter().hasTransit()) {
            //Only the case if we have our own ticker, or items got added by the last thing our tick did
            onTransitAdded();
        }
    }

    @Override
    protected void onTickerRemoved() {
        super.onTickerRemoved();
        if (getTransmitter().hasTransit()) {
            onTransitAdded();
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (transitTicker != null) {
            transitTicker.remove(this);
            transitTicker = null;
        }
        lastTransitTicker = null;
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level != null && !level.isClientSide()) {
            LogisticalTransporterBase transporter = getTransmitter();
            //TODO - 26.3: Evaluate overriding Block#shouldChangedStateKeepBlockEntity to make it so that upgrading lets the entity persist?
            // Also evaluate if there are any other cases where we might want to override that method
            if (!transporter.isUpgrading()) {
                //If the transporter is not currently being upgraded, drop the contents
                //Note: Protect against the block being broken by an auto clicker that might have already checked if it can extract energy
                try (Transaction transaction = TransactionHelper.openTransactionSafe()) {
                    for (TransporterStack stack : transporter.getTransit()) {
                        transporter.drop(level, stack, transaction);
                    }
                    transaction.commit();
                }
            }
        }
    }

    @Override
    public void sideChanged(Direction side, ConnectionType old, ConnectionType type) {
        super.sideChanged(side, old, type);
        //Note: We don't expose a cap for when the connection type is none or push and this method only gets called if type != old,
        // so we can check to ensure that if we are one of the two that the other isn't the other one we don't have a cap for
        if (type == ConnectionType.NONE && old != ConnectionType.PUSH || type == ConnectionType.PUSH && old != ConnectionType.NONE) {
            //We no longer have a capability, invalidate it, which will also notify the level
            invalidateCapability(Capabilities.ITEM.block(), side);
        } else if (old == ConnectionType.NONE && type != ConnectionType.PUSH || old == ConnectionType.PUSH && type != ConnectionType.NONE) {
            //Notify any listeners to our position that we now do have a capability
            //Note: We don't invalidate our impls because we know they are already invalid, so we can short circuit setting them to null from null
            invalidateCapabilities();
        }
    }
}