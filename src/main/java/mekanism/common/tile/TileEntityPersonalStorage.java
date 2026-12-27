package mekanism.common.tile;

import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import mekanism.api.AutomationType;
import mekanism.api.IContentsListener;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.security.ISecurityUtils;
import mekanism.api.security.SecurityMode;
import mekanism.common.component.containers.type.ContainerType;
import mekanism.common.component.containers.type.IContainerType;
import mekanism.common.capabilities.holder.container.IContainerHolder;
import mekanism.common.capabilities.holder.container.MekContainerHelper;
import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.lib.inventory.personalstorage.AbstractPersonalStorageItemInventory;
import mekanism.common.lib.inventory.personalstorage.PersonalStorageManager;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.util.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

public abstract class TileEntityPersonalStorage extends TileEntityMekanism {

    private final ContainerOpenersCounter openersCounter = new ContainerOpenersCounter() {
        @Override
        protected void onOpen(Level level, BlockPos pos, BlockState state) {
            TileEntityPersonalStorage.this.onOpen(level, pos, state);
        }

        @Override
        protected void onClose(Level level, BlockPos pos, BlockState state) {
            TileEntityPersonalStorage.this.onClose(level, pos, state);
        }

        @Override
        protected void openerCountChanged(Level level, BlockPos pos, BlockState state, int oldCount, int openCount) {
            level.blockEvent(pos, state.getBlock(), ChestBlock.EVENT_SET_OPEN_COUNT, openCount);
        }

        @Override
        public boolean isOwnContainer(Player player) {
            return player.containerMenu instanceof MekanismTileContainer<?> container && container.getTileEntity() == TileEntityPersonalStorage.this;
        }
    };

    /// Where the dropped item will look for our contents, `null` as long as nobody asked for our drops. Not saved, whoever asks also breaks the block right away
    @Nullable
    private StorageKey dropKey;
    /// `true` once the contents are stored for [#dropKey]
    private boolean dropStored;
    private long dropTime;
    private boolean unloading;

    protected TileEntityPersonalStorage(Holder<Block> blockProvider, BlockPos pos, BlockState state) {
        super(blockProvider, pos, state);
    }

    @Override
    protected IContainerHolder<IInventorySlot> getInitialInventory(IContentsListener listener) {
        MekContainerHelper<IInventorySlot> builder = MekContainerHelper.forSide(facingSupplier);
        //Note: We always allow manual interaction (even for insertion), as if a player has the GUI open we treat that as they are allowed to interact with it
        // and if the security mode changes we then boot any players who can't interact with it anymore out of the GUI
        //Note: We can just directly pass ourselves as a security object as we know we are present and that we aren't just an owner item
        //Note: we allow access to the slots from all sides as long as it is public, unlike in 1.12 where we always denied the bottom face
        // We did that to ensure that things like hoppers that could check IInventory did not bypass any restrictions
        BiPredicate<ItemResource, AutomationType> canInteract = (_, automationType) ->
              automationType.isManual() || level != null && ISecurityUtils.INSTANCE.getEffectiveSecurityMode(this, level.isClientSide()) == SecurityMode.PUBLIC;
        PersonalStorageManager.createSlots(builder::addContainer, canInteract, listener);
        return builder.build();
    }

    @Override
    public void open(Player player) {
        super.open(player);
        if (!isRemoved() && !player.isSpectator() && level != null) {
            openersCounter.incrementOpeners(player, level, getBlockPos(), getBlockState(), player.getContainerInteractionRange());
        }
    }

    @Override
    public void close(Player player) {
        super.close(player);
        if (!isRemoved() && !player.isSpectator() && level != null) {
            openersCounter.decrementOpeners(player, level, getBlockPos(), getBlockState());
        }
    }

    public void recheckOpen() {
        if (!isRemoved() && level != null) {
            openersCounter.recheckOpeners(level, getBlockPos(), getBlockState());
        }
    }

    protected abstract void onOpen(Level level, BlockPos pos, BlockState state);

    protected abstract void onClose(Level level, BlockPos pos, BlockState state);

    protected abstract Identifier getStat();

    @Override
    public InteractionResult openGui(Level level, Player player) {
        InteractionResult result = super.openGui(level, player);
        if (result.consumesAction() && level instanceof ServerLevel serverLevel) {
            player.awardStat(Stats.CUSTOM.get(getStat()));
            PiglinAi.angerNearbyPiglins(serverLevel, player, true);
        }
        return result;
    }

    /// Points the dropped stack to our contents. They are only stored when this block is removed: whoever asks for the drops might not break the block, and might
    /// ask again and again.
    public void attachStoredContents(ItemStack stack) {
        UUID owner = getOwnerUUID();
        if (level == null || level.isClientSide() || owner == null || ContainerType.ITEM.areContainersEmpty(getInventorySlots())) {
            return;
        }
        if (dropKey == null || !dropKey.owner().equals(owner)) {
            dropKey = new StorageKey(owner, UUID.randomUUID());
            dropStored = false;
        }
        dropTime = level.getGameTime();
        stack.set(MekanismDataComponents.PERSONAL_STORAGE_ID, dropKey.id());
        if (isRemoved() || level.getBlockEntity(worldPosition) != this) {
            //We are gone already: players and some machines remove the block before they ask for the drops
            storeDroppedContents();
        }
    }

    private void storeDroppedContents() {
        //Only store them once, the dropped item might have been opened or placed since then
        if (dropKey != null && !dropStored) {
            dropStored = true;
            PersonalStorageManager.storeContents(dropKey.id(), dropKey.owner(), getInventorySlots());
        }
    }

    @Override
    public void onChunkUnloaded() {
        unloading = true;
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (!unloading && level != null && !level.isClientSide()) {
            storeDroppedContents();
        }
    }

    @Override
    public void clearRemoved() {
        super.clearRemoved();
        unloading = false;
        if (dropStored) {
            //We got put back into the world, our contents are no longer the ones of the dropped item
            dropKey = null;
            dropStored = false;
        }
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter input) {
        super.applyImplicitComponents(input);
        if (level != null && !level.isClientSide()) {
            if (dropKey != null && !dropStored && dropTime == level.getGameTime()) {
                //A machine replaced us with another storage of the same type, which keeps the block entity: what we hold belongs to the item it just got from us
                storeDroppedContents();
                getInventorySlots().forEach(slot -> ContainerType.ITEM.clearContents(slot, null));
                dropKey = null;
                dropStored = false;
            }
            UUID owner = input.get(MekanismDataComponents.OWNER);
            if (owner != null) {
                AbstractPersonalStorageItemInventory storageItemInventory = PersonalStorageManager.getInventoryForUnchecked(input.get(MekanismDataComponents.PERSONAL_STORAGE_ID), owner);
                if (storageItemInventory != null) {
                    List<IInventorySlot> inventorySlots = storageItemInventory.getContainers();
                    List<IInventorySlot> tileSlots = getInventorySlots();
                    //Best effort at copying if for some unknown reason the list sizes don't match
                    int size = Math.min(tileSlots.size(), inventorySlots.size());
                    for (int i = 0; i < size; i++) {
                        tileSlots.get(i).copyContents(inventorySlots.get(i), null);
                    }
                }
            }
        }
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level != null && !level.isClientSide() && getOwnerUUID() == null) {
            //Nobody owns this block (it was placed by a machine), so the dropped item can't store the contents: drop them like a vanilla chest does
            for (IInventorySlot slot : getInventorySlots()) {
                if (!slot.isEmpty()) {
                    InventoryUtils.dropStack(level, pos, null, slot.resource(), slot.amountAsLong(), (lvl, p, _, item) -> Block.popResource(lvl, p, item));
                    ContainerType.ITEM.clearContents(slot, null);
                }
            }
        }
    }

    @Override
    public boolean persistsToItem(IContainerType<?, ?> type) {
        return type != ContainerType.ITEM && super.persistsToItem(type);
    }

    private record StorageKey(UUID owner, UUID id) {
    }
}
