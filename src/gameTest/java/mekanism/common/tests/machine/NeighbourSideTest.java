package mekanism.common.tests.machine;

import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.TileEntityFluidTank;
import mekanism.common.tile.TileEntityLogisticalSorter;
import mekanism.common.tile.qio.TileEntityQIOExporter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

/// Blocks that look at a neighbour have to ask it for the right side.
@ForEachTest(groups = "machine.neighbour_side")
public class NeighbourSideTest {

    @GameTest
    @EmptyTemplate("3x3x3")
    @TestHolder(description = "A logistical sorter sees an inventory behind it that is only open on the side that touches the sorter (#8678).")
    public static void testSorterSeesSidedInventory(final MekGameTestHelper helper) {
        BlockPos inventory = new BlockPos(0, 1, 1), sorter = new BlockPos(1, 1, 1);
        helper.startSequence()
              .thenExecute(() -> {
                  //The slot of a QIO exporter is only open at its back
                  helper.setBlock(inventory, MekanismBlocks.QIO_EXPORTER.defaultState());
                  helper.getBlockEntity(inventory, TileEntityQIOExporter.class).setFacing(Direction.WEST);
                  helper.setBlock(sorter, MekanismBlocks.LOGISTICAL_SORTER.defaultState());
                  helper.getBlockEntity(sorter, TileEntityLogisticalSorter.class).setFacing(Direction.EAST);
              })
              .thenIdle(2)
              .thenExecute(() -> helper.assertTrue(helper.getBlockEntity(sorter, TileEntityLogisticalSorter.class).hasConnectedInventory(),
                    "Expected the sorter to see the inventory behind it"))
              .thenSucceed();
    }

    @GameTest
    @EmptyTemplate("3x4x3")
    @TestHolder(description = "A full fluid tank that ejects down onto a full tank does not push its fluid up into the tank above it (#8685).")
    public static void testTankDoesNotPushUp(final MekGameTestHelper helper) {
        BlockPos bottom = new BlockPos(1, 1, 1), middle = bottom.above(), top = middle.above();
        FluidResource water = FluidResource.of(Fluids.WATER);
        helper.startSequence()
              .thenExecute(() -> {
                  for (BlockPos pos : new BlockPos[]{bottom, middle, top}) {
                      helper.setBlock(pos, MekanismBlocks.BASIC_FLUID_TANK.defaultState());
                  }
                  TileEntityFluidTank full = helper.getBlockEntity(bottom, TileEntityFluidTank.class);
                  full.fluidTank.setContents(water, full.fluidTank.capacityAsInt(water), null);
                  TileEntityFluidTank ejecting = helper.getBlockEntity(middle, TileEntityFluidTank.class);
                  //It has to be full: water that comes back up goes into this tank first, which nobody can see
                  ejecting.fluidTank.setContents(water, ejecting.fluidTank.capacityAsInt(water), null);
                  ejecting.setActive(true);
              })
              .thenIdle(20)
              .thenExecute(() -> {
                  int above = helper.getBlockEntity(top, TileEntityFluidTank.class).fluidTank.amountAsInt();
                  int left = helper.getBlockEntity(middle, TileEntityFluidTank.class).fluidTank.amountAsInt();
                  int capacity = helper.getBlockEntity(middle, TileEntityFluidTank.class).fluidTank.capacityAsInt(water);
                  helper.assertTrue(above == 0 && left == capacity, "Expected the water to stay in the middle tank, it has " + left + " and the top tank " + above);
              }).thenSucceed();
    }
}
