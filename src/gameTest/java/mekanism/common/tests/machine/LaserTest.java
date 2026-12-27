package mekanism.common.tests.machine;

import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.laser.TileEntityLaser;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "machine.laser")
public class LaserTest {

    @GameTest(timeoutTicks = 10 * SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that a powered laser breaks a block of cobblestone within a few seconds.")
    public static void laserBreaksBlock(final DynamicTest test) {
        test.registerGameTestTemplate(() -> StructureTemplateBuilder.withSize(3, 1, 1)
              .set(0, 0, 0, MekanismBlocks.LASER.defaultState().setValue(BlockStateProperties.FACING, Direction.EAST))
              .set(2, 0, 0, Blocks.COBBLESTONE.defaultBlockState())
        );
        test.onGameTest(MekGameTestHelper.class, helper -> {
            helper.onEachTick(() -> {
                var energy = helper.getBlockEntity(0, 0, 0, TileEntityLaser.class).energyContainer();
                energy.setEnergy(energy.getCapacityAsLong(), null);
            });
            helper.succeedWhen(() -> helper.assertBlockPresent(Blocks.AIR, 2, 0, 0));
        });
    }
}
