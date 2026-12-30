package mekanism.common.tests.machine;

import mekanism.api.inventory.IInventorySlot;
import mekanism.common.content.miner.MinerItemStackFilter;
import mekanism.common.content.miner.ThreadMinerSearch.State;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.machine.TileEntityDigitalMiner;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "machine.digital_miner")
public class MinerInvalidPositionTest {

    private static final BlockPos MINER = new BlockPos(4, 1, 5);
    //The miner starts at the highest x
    private static final BlockPos FIRST = new BlockPos(7, 2, 1);
    private static final BlockPos LAST = new BlockPos(1, 2, 1);

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a digital miner does not place a two block high replacement where the second block has no room, and goes on with the next block.")
    public static void tallReplacementKeepsBlockAbove(final MekGameTestHelper helper) {
        TileEntityDigitalMiner miner = placeMiner(helper);
        Block tall = MekanismBlocks.SEISMIC_VIBRATOR.value();
        filter(helper, miner, FIRST, Blocks.IRON_ORE, tall.asItem(), true);
        filter(helper, miner, LAST, Blocks.GOLD_ORE, Items.AIR, false);
        helper.setBlock(FIRST.above(), Blocks.DIAMOND_BLOCK);
        miner.getInventorySlots().getFirst().setContents(ItemResource.of(tall), 1, null);
        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              .thenWaitUntil(() -> {
                  charge(miner);
                  helper.assertBlockPresent(Blocks.AIR, LAST);
              }).thenExecute(() -> {
                  helper.assertBlockPresent(Blocks.DIAMOND_BLOCK, FIRST.above());
                  helper.assertBlockPresent(Blocks.IRON_ORE, FIRST);
                  assertStored(helper, miner, tall.asItem(), 1);
                  assertStored(helper, miner, Items.IRON_ORE, 0);
                  assertStored(helper, miner, Items.RAW_IRON, 0);
              }).thenSucceed();
    }

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a digital miner goes on with the next block when the required replacement can't be placed.")
    public static void requiredReplacementDoesNotBlock(final MekGameTestHelper helper) {
        TileEntityDigitalMiner miner = placeMiner(helper);
        filter(helper, miner, FIRST, Blocks.IRON_ORE, Items.TORCH, true);
        filter(helper, miner, LAST, Blocks.GOLD_ORE, Items.AIR, false);
        helper.setBlock(FIRST.below(), Blocks.AIR);
        miner.getInventorySlots().getFirst().setContents(ItemResource.of(Items.TORCH), 1, null);
        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              .thenWaitUntil(() -> {
                  charge(miner);
                  helper.assertBlockPresent(Blocks.AIR, LAST);
              }).thenExecute(() -> {
                  helper.assertBlockPresent(Blocks.IRON_ORE, FIRST);
                  assertStored(helper, miner, Items.TORCH, 1);
              }).thenSucceed();
    }

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a digital miner mines a block whose optional replacement can't be placed, and keeps the replacement.")
    public static void optionalReplacementIsKept(final MekGameTestHelper helper) {
        TileEntityDigitalMiner miner = placeMiner(helper);
        filter(helper, miner, FIRST, Blocks.IRON_ORE, Items.TORCH, false);
        helper.setBlock(FIRST.below(), Blocks.AIR);
        miner.getInventorySlots().getFirst().setContents(ItemResource.of(Items.TORCH), 1, null);
        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              .thenWaitUntil(() -> {
                  charge(miner);
                  helper.assertBlockPresent(Blocks.AIR, FIRST);
              }).thenExecute(() -> assertStored(helper, miner, Items.TORCH, 1))
              .thenSucceed();
    }

    @GameTest(timeoutTicks = 30 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a digital miner leaves an unbreakable block alone that was placed after the search.")
    public static void unbreakableAfterSearchIsKept(final MekGameTestHelper helper) {
        TileEntityDigitalMiner miner = placeMiner(helper);
        filter(helper, miner, FIRST, Blocks.BEDROCK, Items.AIR, false);
        filter(helper, miner, FIRST, Blocks.IRON_ORE, Items.AIR, false);
        filter(helper, miner, LAST, Blocks.GOLD_ORE, Items.AIR, false);
        helper.startSequence()
              .thenExecuteAfter(2, miner::start)
              //It has no energy yet, so it can't have mined anything
              .thenWaitUntil(() -> helper.assertTrue(miner.searcher.state == State.FINISHED && miner.getToMine() == 2, "Search not finished"))
              .thenExecute(() -> helper.setBlock(FIRST, Blocks.BEDROCK))
              .thenWaitUntil(() -> {
                  charge(miner);
                  helper.assertBlockPresent(Blocks.AIR, LAST);
              }).thenExecute(() -> helper.assertBlockPresent(Blocks.BEDROCK, FIRST))
              .thenSucceed();
    }

    private static TileEntityDigitalMiner placeMiner(MekGameTestHelper helper) {
        helper.setBlock(MINER, MekanismBlocks.DIGITAL_MINER.value());
        TileEntityDigitalMiner miner = helper.getBlockEntity(MINER, TileEntityDigitalMiner.class);
        MekanismBlocks.DIGITAL_MINER.value().setPlacedBy(helper.getLevel(), helper.absolutePos(MINER), miner.getBlockState(), null, ItemStack.EMPTY);
        int y = helper.absolutePos(FIRST).getY();
        miner.setRadiusFromPacket(4);
        miner.setMinYFromPacket(y);
        miner.setMaxYFromPacket(y);
        return miner;
    }

    private static void filter(MekGameTestHelper helper, TileEntityDigitalMiner miner, BlockPos pos, Block ore, Item replacement, boolean required) {
        helper.setBlock(pos, ore);
        MinerItemStackFilter filter = new MinerItemStackFilter();
        filter.setItemType(ItemResource.of(ore));
        filter.replaceTarget = replacement;
        filter.requiresReplacement = required;
        miner.getFilterManager().addFilter(filter);
    }

    private static void charge(TileEntityDigitalMiner miner) {
        miner.getEnergyContainer().setEnergy(miner.getEnergyContainer().getCapacityAsLong(), null);
    }

    private static void assertStored(MekGameTestHelper helper, TileEntityDigitalMiner miner, Item item, long expected) {
        long stored = 0;
        for (IInventorySlot slot : miner.getInventorySlots()) {
            if (slot.resource().is(item)) {
                stored += slot.amountAsLong();
            }
        }
        helper.assertTrue(stored == expected, "The miner holds " + stored + " of " + item + " instead of " + expected);
    }
}
