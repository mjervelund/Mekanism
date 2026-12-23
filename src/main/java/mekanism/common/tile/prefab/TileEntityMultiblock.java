package mekanism.common.tile.prefab;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import mekanism.api.IConfigurable;
import mekanism.api.IContentsListener;
import mekanism.api.SerializationConstants;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.heat.IHeatHandler;
import mekanism.api.text.EnumColor;
import mekanism.client.SparkleAnimation;
import mekanism.common.MekanismLang;
import mekanism.common.capabilities.holder.container.IContainerHolder;
import mekanism.common.component.containers.type.ContainerType;
import mekanism.common.component.containers.type.IContainerType;
import mekanism.common.config.MekanismConfig;
import mekanism.common.integration.computer.BoundMethodHolder;
import mekanism.common.integration.computer.FactoryRegistry;
import mekanism.common.integration.computer.MethodRestriction;
import mekanism.common.integration.computer.annotation.ComputerMethod;
import mekanism.common.inventory.container.MekanismContainer;
import mekanism.common.inventory.container.sync.dynamic.SyncMapper;
import mekanism.common.lib.multiblock.FormationProtocol.FormationResult;
import mekanism.common.lib.multiblock.IMultiblock;
import mekanism.common.lib.multiblock.IStructuralMultiblock;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.lib.multiblock.Structure;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.util.EnumUtils;
import mekanism.common.util.MekanismUtils;
import mekanism.common.util.WorldUtils;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

public abstract class TileEntityMultiblock<T extends MultiblockData> extends TileEntityMekanism implements IMultiblock<T>, IConfigurable {

    private Structure structure = Structure.INVALID;

    private final T defaultMultiblock = createMultiblock();

    /// This multiblock's previous "has structure" state.
    private boolean prevStructure;

    /// Whether this multiblock segment is rendering the structure.
    private boolean isMaster;

    /// This multiblock segment's cached inventory ID
    @Nullable
    private UUID cachedID = null;

    // start at 100 to make sure we run the animation
    private long unformedTicks = 5L * SharedConstants.TICKS_PER_SECOND;

    /// The multiblock locations set {@link #structureSides} was computed for. Formation assigns a new set to each
    /// multiblock and never changes it afterwards, so identity tells whether the cached bits are still valid.
    @Nullable
    private Set<BlockPos> structureSidesFor;
    /// Bit {@code 1 << side.ordinal()} is set when the neighbour on that side is part of the multiblock.
    private int structureSides;

    /// Whether this block is off its chunk's block entity ticker list because it had nothing to do, see [#sleepIfIdle(ServerLevel)].
    private boolean tickerRemoved;

    public TileEntityMultiblock(Holder<Block> blockProvider, BlockPos pos, BlockState state) {
        super(blockProvider, pos, state);
        cacheCoord();
    }

    @Override
    public void setStructure(Structure structure) {
        this.structure = structure;
        wakeNode();
    }

    @Override
    public Structure getStructure() {
        return structure;
    }

    @Override
    public T getDefaultData() {
        return defaultMultiblock;
    }

    @Override
    protected void onUpdateClient(Level level) {
        super.onUpdateClient(level);
        if (!getMultiblock().isFormed()) {
            unformedTicks++;
            if (!playersUsing.isEmpty()) {
                for (Player player : new HashSet<>(playersUsing)) {
                    player.closeContainer();
                }
            }
        } else {
            unformedTicks = 0;
        }
    }

    /// {@return `true` if this block has nothing to do in its own tick while the multiblock stays as it is}
    ///
    /// Only plain casings, which are most blocks of a multiblock, may return `true`. Anything that a tick of the block reacts to and that is not a change
    /// of the structure (see [Structure]) has to call [#wakeNode()].
    protected boolean canSleepWhileFormed(T multiblock) {
        return false;
    }

    /// Takes this casing off its chunk's block entity ticker list while the multiblock is formed and the casing is not the block that ticks it, so the
    /// thousands of casings of large towers and turbines do not each cost a ticker entry and a tile tick every tick.
    private void sleepIfIdle(ServerLevel level) {
        T multiblock = getMultiblock();
        if (isMaster || !multiblock.isFormed() || !prevStructure || !multiblock.hasMaster || multiblock.inventoryID == null || !multiblock.inventoryID.equals(cachedID)
            || structure.needsNodeTick(level) || isRemoved() || !canSleepWhileFormed(multiblock)) {
            return;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(worldPosition.getX()), SectionPos.blockToSectionCoord(worldPosition.getZ()));
        if (chunk != null && chunk.getBlockEntity(worldPosition, LevelChunk.EntityCreationType.CHECK) == this) {
            chunk.removeBlockEntityTicker(worldPosition);
            tickerRemoved = true;
            structure.markNodeSleeping();
        }
    }

    /// {@return `true` while this block is off its chunk's block entity ticker list because it had nothing to do}
    public boolean isTickerRemoved() {
        return tickerRemoved;
    }

    @Override
    public void wakeNode() {
        if (tickerRemoved && level instanceof ServerLevel serverLevel) {
            tickerRemoved = false;
            if (!isRemoved()) {
                LevelChunk chunk = serverLevel.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(worldPosition.getX()), SectionPos.blockToSectionCoord(worldPosition.getZ()));
                if (chunk != null && chunk.getBlockEntity(worldPosition, LevelChunk.EntityCreationType.CHECK) == this) {
                    chunk.updateBlockEntityTicker(this);
                }
            }
        }
    }

    @Override
    protected void onAdjacentHeatChanged() {
        wakeNode();
    }

    @Override
    public void markDirtyComparator() {
        super.markDirtyComparator();
        if (supportsComparator()) {
            wakeNode();
        }
    }

    @Override
    protected boolean onUpdateServer(ServerLevel level) {
        //Being ticked means the chunk (re)registered our ticker, for example after a reload or a block state change
        tickerRemoved = false;
        boolean needsPacket = super.onUpdateServer(level);
        if (ticker >= 3) {
            structure.tick(level, this, ticker % MekanismUtils.TICKS_PER_HALF_SECOND == 0);
        }
        T multiblock = getMultiblock();
        if (isMaster() && multiblock.isFormed() && multiblock.recheckStructure) {
            multiblock.recheckStructure = false;
            getStructure().doImmediateUpdate(level, this, ticker % MekanismUtils.TICKS_PER_HALF_SECOND == 0);
            T newMultiblock = getMultiblock();
            if (newMultiblock != multiblock && !newMultiblock.isFormed()) {
                //force it to sync if it just unformed
                getManager().handleDirtyMultiblock(multiblock);
            }
            multiblock = newMultiblock;
        }
        if (multiblock.isFormed()) {
            if (!prevStructure) {
                structureChanged(level, multiblock);
                prevStructure = true;
                needsPacket = true;
            }
            if (multiblock.inventoryID != null) {
                UUID oldCachedID = cachedID;
                cachedID = multiblock.inventoryID;
                if (oldCachedID != cachedID) {
                    markForSave();
                }
                if (isMaster()) {
                    if (multiblock.tick(level)) {
                        needsPacket = true;
                    }
                    getManager().markTicked(multiblock);
                }
            }
        } else {
            if (!playersUsing.isEmpty()) {
                playersUsing.forEach(Player::closeContainer);
            }
            if (prevStructure) {
                structureChanged(level, multiblock);
                prevStructure = false;
                needsPacket = true;
            }
            isMaster = false;
        }
        needsPacket |= onUpdateServer(level, multiblock);
        sleepIfIdle(level);
        return needsPacket;
    }

    /// @return if we need an update packet
    protected boolean onUpdateServer(ServerLevel level, T multiblock) {
        return false;
    }

    @Override
    public void resetForFormed() {
        //TODO: Note, this seems to work fine as is, but there is a chance that we also need
        // to be updating the cache using the old multiblock to allow for it to save properly
        //Clear this multiblock being master, and also mark it as we don't have a structure
        // as this method is only called when we have a formed multiblock so we want to just
        // treat it as us unforming if formed and then reforming
        isMaster = false;
        prevStructure = false;
    }

    protected void structureChanged(ServerLevel level, T multiblock) {
        invalidateCapabilitiesFull();
        if (multiblock.isFormed() && !multiblock.hasMaster && canBeMaster()) {
            multiblock.hasMaster = true;
            isMaster = true;
            //Force update the structure's comparator level as it may be incorrect due to not having a capacity while unformed
            multiblock.forceUpdateComparatorLevel();
            //If we are the block that is rendering the structure make sure to tell all the valves to update their comparator levels
            multiblock.notifyAllUpdateComparator(level);
        }
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        BlockPos pos = getBlockPos();
        for (Direction side : EnumUtils.DIRECTIONS) {
            mutable.setWithOffset(pos, side);
            if (!multiblock.isFormed() || !multiblock.isKnownLocation(mutable)) {
                BlockEntity tile = WorldUtils.getTileEntity(level, mutable);
                if (!level.isEmptyBlock(mutable) && (tile == null || tile.getClass() != getClass()) && !(tile instanceof IStructuralMultiblock || tile instanceof IMultiblock)) {
                    WorldUtils.notifyNeighborOfChange(level, mutable, pos);
                }
            }
        }
        if (!multiblock.isFormed()) {
            //If we have no structure just mark the comparator as dirty for each block,
            // this will only perform neighbor updates if the block supports comparators
            markDirtyComparator();
        }
    }

    @Override
    protected boolean makesComparatorDirty(IContainerType<?, ?> type) {
        //Comparators are handled via the multiblock, no special listeners are needed
        return false;
    }

    @Override
    public boolean canBeMaster() {
        return true;
    }

    @Override
    public InteractionResult onActivate(Level level, Player player, InteractionHand hand) {
        if (player.isShiftKeyDown() || !getMultiblock().isFormed()) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        return openGui(level, player);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && !level.isClientSide()) {
            structure.invalidate(level);
        }
    }

    @Override
    public boolean shouldDumpRadiation() {
        //We handle dumping radiation separately for multiblocks
        return false;
    }

    @Override
    public void resetCache() {
        cachedID = null;
    }

    @Nullable
    @Override
    public UUID getCacheID() {
        return cachedID;
    }

    @Override
    public void setCacheID(UUID id) {
        if (!id.equals(cachedID)) {
            cachedID = id;
            markForSave();
        }
    }

    @Override
    public boolean isMaster() {
        return isMaster;
    }

    @Override
    public void writeReducedUpdatedTag(ValueOutput output) {
        super.writeReducedUpdatedTag(output);
        output.putBoolean(SerializationConstants.RENDERING, isMaster());
        T multiblock = getMultiblock();
        output.putBoolean(SerializationConstants.HAS_STRUCTURE, multiblock.isFormed());
        if (multiblock.isFormed() && isMaster()) {
            multiblock.writeUpdateTag(output);
        }
    }

    @Override
    public void handleUpdateTag(ValueInput input) {
        super.handleUpdateTag(input);
        isMaster = input.getBooleanOr(SerializationConstants.RENDERING, false);
        T multiblock = getMultiblock();
        multiblock.setFormedForce(input.getBooleanOr(SerializationConstants.HAS_STRUCTURE, false));
        if (isMaster()) {
            if (multiblock.isFormed()) {
                multiblock.readUpdateTag(input);
                doMultiblockSparkle(multiblock);
            } else {
                // this will consecutively be set on the server
                isMaster = false;
            }
        }
        prevStructure = multiblock.isFormed();
    }

    /// Only call on the client
    private void doMultiblockSparkle(T multiblock) {
        if (level != null && level.isClientSide() && multiblock.renderLocation != null && !prevStructure && unformedTicks >= 5) {
            //If player is within 40 blocks (1,600 = 40^2), show the status message/sparkles
            //Note: Do not change this from LocalPlayer to Player, or it will cause class loading issues on the server
            // due to trying to validate if the value is actually a Player
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && worldPosition.distSqr(player.blockPosition()) <= 1_600) {
                if (MekanismConfig.client.enableMultiblockFormationParticles.get()) {
                    new SparkleAnimation(this, multiblock.renderLocation, multiblock.length() - 1, multiblock.width() - 1, multiblock.height() - 1).run(level);
                } else {
                    player.sendOverlayMessage(MekanismLang.MULTIBLOCK_FORMED_CHAT.translateColored(EnumColor.INDIGO));
                }
            }
        }
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (!getMultiblock().isFormed()) {
            cachedID = input.read(SerializationConstants.INVENTORY_ID, UUIDUtil.CODEC).orElse(null);
        }
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        //Note: We don't bother validating here the cache still exists as it is irrelevant and unused until attempting to form the multiblock
        // at which point it will gracefully handle multiblock tiles with stale ids and clear them
        output.storeNullable(SerializationConstants.INVENTORY_ID, UUIDUtil.CODEC, cachedID);
    }

    @Override
    public void addContainerTrackers(MekanismContainer container) {
        super.addContainerTrackers(container);
        SyncMapper.INSTANCE.setup(container, getMultiblock().getClass(), this::getMultiblock);
    }

    @Override
    public boolean persists(IContainerType<?, ?> type) {
        if (type == ContainerType.ITEM) {
            return false;
        }
        return super.persists(type);
    }

    @Override
    protected IContainerHolder<IInventorySlot> getInitialInventory(IContentsListener listener) {
        return _ -> getMultiblock().getInventorySlots();
    }

    @Override
    public void onNeighborChange(LevelReader level, BlockPos neighborPos) {
        super.onNeighborChange(level, neighborPos);
        //TODO - V11: Make this properly support changing blocks inside the structure when they aren't touching any part of the multiblocks
        if (!level.isClientSide()) {
            T multiblock = getMultiblock();
            if (multiblock.isPositionInsideBounds(getStructure(), level, neighborPos)) {
                //If the neighbor change happened from inside the bounds of the multiblock,
                if (level.isEmptyBlock(neighborPos) || !multiblock.internalLocations.contains(neighborPos)) {
                    //And we are not already an internal part of the structure, or we are changing an internal part to air
                    // then we mark the structure as needing to be re-validated
                    //Note: This isn't a super accurate check as if a node gets replaced by command or mod with say dirt
                    // it won't know to invalidate it but oh well. (See java docs on internalLocations for more caveats)
                    getStructure().markForUpdate(this.level, true);
                }
            }
        }
    }

    @Override
    public InteractionResult onRightClick(Level level, Player player) {
        if (!level.isClientSide() && !getMultiblock().isFormed()) {
            FormationResult result = getStructure().runUpdate(level);
            if (!result.isFormed() && result.getResultText() != null) {
                player.sendSystemMessage(result.getResultText());
                return InteractionResult.SUCCESS_SERVER;
            }
        }
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResult onSneakRightClick(Level level, Player player) {
        return InteractionResult.PASS;
    }

    @Nullable
    @Override
    public IHeatHandler getAdjacent(Direction side) {
        if ((getStructureSides() & (1 << side.ordinal())) != 0) {
            return null;
        }
        return super.getAdjacent(side);
    }

    /// {@return whether there is a heat handler next to this block that is not part of the multiblock, so that [#simulateAdjacent] has something to do}
    protected boolean hasAdjacentHeatHandler() {
        if (!canHandleHeat()) {
            //For example the evaporation controller
            return false;
        }
        int structureSides = getStructureSides();
        for (Direction side : EnumUtils.DIRECTIONS) {
            if ((structureSides & (1 << side.ordinal())) == 0 && super.getAdjacent(side) != null) {
                return true;
            }
        }
        return false;
    }

    /// {@return bit mask by [Direction#ordinal()] of the sides on which the neighbour belongs to the multiblock}
    private int getStructureSides() {
        //Called for every casing each tick, so remember which neighbours belong to the structure instead of looking up
        // a new BlockPos in the locations set each time
        Set<BlockPos> locations = getMultiblock().locations;
        if (locations != structureSidesFor) {
            int sides = 0;
            BlockPos pos = getBlockPos();
            for (Direction direction : EnumUtils.DIRECTIONS) {
                if (locations.contains(pos.relative(direction))) {
                    sides |= 1 << direction.ordinal();
                }
            }
            structureSides = sides;
            structureSidesFor = locations;
        }
        return structureSides;
    }

    //Methods relating to IComputerTile
    public boolean exposesMultiblockToComputer() {
        return true;
    }

    @Override
    public boolean isComputerCapabilityPersistent() {
        //We are not persistent regardless of if our tile has support, unless we don't expose the multiblock itself to the computer
        return !exposesMultiblockToComputer() && super.isComputerCapabilityPersistent();
    }

    @Override
    public void getComputerMethods(BoundMethodHolder holder) {
        super.getComputerMethods(holder);
        if (exposesMultiblockToComputer()) {
            T multiblock = getMultiblock();
            if (multiblock.isFormed()) {
                //Only expose the multiblock's methods if we are formed, when the formation state changes
                // our capabilities are invalidated, so should end up getting rechecked and this called by
                // the various computer integration mods, and allow us to only expose the multiblock's methods
                // as even existing if the multiblock is complete
                FactoryRegistry.bindTo(holder, multiblock);
            }
        }
    }

    @ComputerMethod(restriction = MethodRestriction.MULTIBLOCK)
    boolean isFormed() {
        return getMultiblock().isFormed();
    }
    //End methods IComputerTile
}