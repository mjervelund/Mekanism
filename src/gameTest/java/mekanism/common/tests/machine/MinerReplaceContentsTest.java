package mekanism.common.tests.machine;

import java.util.List;
import java.util.UUID;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.content.miner.MinerItemStackFilter;
import mekanism.common.lib.inventory.personalstorage.AbstractPersonalStorageItemInventory;
import mekanism.common.lib.inventory.personalstorage.PersonalStorageManager;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.tile.TileEntityPersonalStorage;
import mekanism.common.tile.machine.TileEntityDigitalMiner;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "machine.digital_miner")
public class MinerReplaceContentsTest {

    private static final UUID OWNER = UUID.fromString("0f2b5d8a-52a1-4a35-9b53-6a2b1f7c9e02");
    private static final BlockPos MINER = new BlockPos(4, 1, 5);
    private static final BlockPos SHULKER = new BlockPos(1, 1, 1);
    private static final BlockPos BARREL = new BlockPos(4, 1, 1);
    private static final BlockPos CUBE = new BlockPos(7, 1, 1);
    private static final long ENERGY = 12_345;

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that blocks a digital miner uses as replacement keep what their item stores.")
    public static void replacementKeepsContents(final MekGameTestHelper helper) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(NonNullList.of(ItemStack.EMPTY, new ItemStack(Items.DIAMOND, 7))));
        shulker.set(DataComponents.CUSTOM_NAME, Component.literal("kept"));

        ItemStack barrel = new ItemStack(MekanismBlocks.PERSONAL_BARREL.asItem());
        barrel.set(MekanismDataComponents.OWNER, OWNER);
        ItemAccess barrelAccess = ItemAccess.forStack(barrel);
        AbstractPersonalStorageItemInventory stored = PersonalStorageManager.getInventoryFor(barrelAccess, OWNER, null);
        helper.assertTrue(stored != null, "No inventory for the personal barrel");
        stored.getContainers().getFirst().setContents(ItemResource.of(Items.DIAMOND), 9, null);
        barrel = barrelAccess.getResource().toStack();

        ItemStack cube = new ItemStack(MekanismBlocks.BASIC_ENERGY_CUBE.asItem());
        cube.set(MekanismDataComponents.ATTACHED_ENERGY, ENERGY);

        helper.setBlock(MINER, MekanismBlocks.DIGITAL_MINER.value());
        TileEntityDigitalMiner miner = helper.getBlockEntity(MINER, TileEntityDigitalMiner.class);
        MekanismBlocks.DIGITAL_MINER.value().setPlacedBy(helper.getLevel(), helper.absolutePos(MINER), miner.getBlockState(), null, ItemStack.EMPTY);
        int y = helper.absolutePos(SHULKER).getY();
        miner.setRadiusFromPacket(4);
        miner.setMinYFromPacket(y);
        miner.setMaxYFromPacket(y);
        replace(helper, miner, 0, SHULKER, Blocks.IRON_ORE, shulker);
        replace(helper, miner, 1, BARREL, Blocks.GOLD_ORE, barrel);
        replace(helper, miner, 2, CUBE, Blocks.COPPER_ORE, cube);

        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              .thenWaitUntil(() -> {
                  miner.getEnergyContainer().setEnergy(miner.getEnergyContainer().getCapacityAsLong(), null);
                  helper.assertBlockPresent(Blocks.SHULKER_BOX, SHULKER);
                  helper.assertBlockPresent(MekanismBlocks.PERSONAL_BARREL.value(), BARREL);
                  helper.assertBlockPresent(MekanismBlocks.BASIC_ENERGY_CUBE.value(), CUBE);
              }).thenExecute(() -> {
                  ShulkerBoxBlockEntity placedShulker = helper.getBlockEntity(SHULKER, ShulkerBoxBlockEntity.class);
                  helper.assertTrue(placedShulker.getItem(0).is(Items.DIAMOND) && placedShulker.getItem(0).count() == 7, "The shulker box lost its contents");
                  helper.assertTrue(placedShulker.hasCustomName(), "The shulker box lost its name");
                  TileEntityPersonalStorage placedBarrel = helper.getBlockEntity(BARREL, TileEntityPersonalStorage.class);
                  List<IInventorySlot> slots = placedBarrel.getInventorySlots();
                  helper.assertTrue(slots.getFirst().resource().is(Items.DIAMOND) && slots.getFirst().amountAsLong() == 9, "The personal barrel lost its contents");
                  helper.assertTrue(OWNER.equals(placedBarrel.getOwnerUUID()), "The personal barrel lost its owner");
                  long energy = helper.getBlockEntity(CUBE, TileEntityEnergyCube.class).getEnergyContainer().getAmountAsLong();
                  helper.assertTrue(energy == ENERGY, "The energy cube holds " + energy + " instead of " + ENERGY);
              }).thenSucceed();
    }

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a filled copper chest gives its contents to the digital miner that replaces it with another kind of copper chest.")
    public static void replacedCopperChestGivesContents(final MekGameTestHelper helper) {
        Block chest = Blocks.COPPER_CHEST.weathering().unaffected();
        Block replacement = Blocks.COPPER_CHEST.waxed().unaffected();
        helper.setBlock(MINER, MekanismBlocks.DIGITAL_MINER.value());
        TileEntityDigitalMiner miner = helper.getBlockEntity(MINER, TileEntityDigitalMiner.class);
        MekanismBlocks.DIGITAL_MINER.value().setPlacedBy(helper.getLevel(), helper.absolutePos(MINER), miner.getBlockState(), null, ItemStack.EMPTY);
        int y = helper.absolutePos(BARREL).getY();
        miner.setRadiusFromPacket(4);
        miner.setMinYFromPacket(y);
        miner.setMaxYFromPacket(y);
        replace(helper, miner, 0, BARREL, chest, new ItemStack(replacement));
        helper.getBlockEntity(BARREL, ChestBlockEntity.class).setItem(4, new ItemStack(Items.DIAMOND, 7));

        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              .thenWaitUntil(() -> {
                  miner.getEnergyContainer().setEnergy(miner.getEnergyContainer().getCapacityAsLong(), null);
                  helper.assertBlockPresent(replacement, BARREL);
              }).thenExecute(() -> {
                  helper.assertTrue(helper.getBlockEntity(BARREL, ChestBlockEntity.class).isEmpty(), "The new chest is not empty");
                  long diamonds = 0, chests = 0;
                  for (IInventorySlot slot : miner.getInventorySlots()) {
                      if (slot.resource().is(Items.DIAMOND)) {
                          diamonds += slot.amountAsLong();
                      } else if (slot.resource().is(chest.asItem())) {
                          chests += slot.amountAsLong();
                      }
                  }
                  helper.assertTrue(diamonds == 7 && chests == 1, "The miner holds " + diamonds + " diamonds and " + chests + " chests instead of 7 and 1");
              }).thenSucceed();
    }

    private static void replace(MekGameTestHelper helper, TileEntityDigitalMiner miner, int slot, BlockPos pos, Block ore, ItemStack replacement) {
        helper.setBlock(pos, ore);
        Item target = replacement.getItem();
        MinerItemStackFilter filter = new MinerItemStackFilter();
        filter.setItemType(ItemResource.of(ore));
        filter.replaceTarget = target;
        filter.requiresReplacement = true;
        miner.getFilterManager().addFilter(filter);
        miner.getInventorySlots().get(slot).setContents(ItemResource.of(replacement), 1, null);
    }
}
