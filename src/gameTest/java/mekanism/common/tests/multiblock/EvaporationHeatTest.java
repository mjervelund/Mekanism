package mekanism.common.tests.multiblock;

import mekanism.api.heat.HeatAPI;
import mekanism.api.heat.IHeatCapacitor;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.machine.TileEntityResistiveHeater;
import mekanism.common.tile.multiblock.TileEntityThermalEvaporationBlock;
import mekanism.common.tile.multiblock.TileEntityThermalEvaporationController;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "multiblock.evaporation")
public class EvaporationHeatTest {

    //Tower occupies x 1..4, y 0..2, z 1..4; the heater touches the outside of the west wall
    private static final int HEATER_X = 0, HEATER_Y = 1, HEATER_Z = 2;
    private static final int CASING_X = 1, CASING_Y = 1, CASING_Z = 2;

    @GameTest
    @TestHolder(description = "A hot evaporation tower gives heat to a cold heat handler next to an outer casing, and only through the casings that touch it.")
    public static void testCasingHeatsNeighbour(final DynamicTest test) {
        test.registerGameTestTemplate(() -> {
            StructureTemplateBuilder builder = tower();
            builder.set(HEATER_X, HEATER_Y, HEATER_Z, MekanismBlocks.RESISTIVE_HEATER.defaultState());
            return builder;
        });
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenWaitUntil(() -> helper.assertTrue(helper.getBlockEntity(CASING_X, CASING_Y, CASING_Z, TileEntityThermalEvaporationBlock.class)
                    .getMultiblock().isFormed(), "Evaporation tower did not form"))
              .thenMap(() -> {
                  TileEntityResistiveHeater heater = helper.getBlockEntity(HEATER_X, HEATER_Y, HEATER_Z, TileEntityResistiveHeater.class);
                  IHeatCapacitor tower = helper.getBlockEntity(CASING_X, CASING_Y, CASING_Z, TileEntityThermalEvaporationBlock.class).getHeatCapacitor();
                  helper.assertTrue(tower != null, "Casing has no heat capacitor");
                  double before = heater.getTemperature();
                  try (Transaction transaction = Transaction.openRoot()) {
                      tower.handleHeat(tower.getHeatCapacity() * 1_000, transaction);
                      transaction.commit();
                  }
                  helper.assertTrue(tower.getTemperature() > before + 500, "Tower did not heat up");
                  return before;
              })
              .thenWaitUntil(before -> {
                  double now = helper.getBlockEntity(HEATER_X, HEATER_Y, HEATER_Z, TileEntityResistiveHeater.class).getTemperature();
                  helper.assertTrue(now > before + 1, "Heater next to the tower did not warm up: " + before + " -> " + now);
              })
              .thenSucceed()
        );
    }

    @GameTest
    @TestHolder(description = "Casings of a formed tower stop ticking, and tick again when a heat handler appears next to them or the tower breaks and forms again.")
    public static void testCasingsSleepAndWake(final DynamicTest test) {
        test.registerGameTestTemplate(() -> tower());
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenWaitUntil(() -> assertSleeping(helper, CASING_X, CASING_Y, CASING_Z, true))
              .thenExecute(() -> {
                  helper.assertTrue(casing(helper, 4, 1, 3).isTickerRemoved(), "A second casing still ticks");
                  helper.assertTrue(helper.getBlockEntity(2, 1, 1, TileEntityThermalEvaporationController.class).getMultiblock().isFormed(), "Tower is not formed");
                  //A cold handler next to a sleeping casing of a hot tower has to be warmed up
                  IHeatCapacitor tower = casing(helper, CASING_X, CASING_Y, CASING_Z).getHeatCapacitor();
                  helper.assertTrue(tower != null, "Casing has no heat capacitor");
                  try (Transaction transaction = Transaction.openRoot()) {
                      tower.handleHeat(tower.getHeatCapacity() * 1_000, transaction);
                      transaction.commit();
                  }
                  helper.setBlock(HEATER_X, HEATER_Y, HEATER_Z, MekanismBlocks.RESISTIVE_HEATER.defaultState());
              })
              .thenWaitUntil(() -> {
                  double now = helper.getBlockEntity(HEATER_X, HEATER_Y, HEATER_Z, TileEntityResistiveHeater.class).getTemperature();
                  helper.assertTrue(now > HeatAPI.AMBIENT_TEMP + 1, "Heater placed next to a sleeping casing did not warm up: " + now);
              })
              .thenExecute(() -> {
                  helper.assertTrue(!casing(helper, CASING_X, CASING_Y, CASING_Z).isTickerRemoved(), "Casing with a heat handler next to it stopped ticking");
                  helper.assertTrue(casing(helper, 4, 1, 3).isTickerRemoved(), "Casing without a heat handler was not left alone");
                  //Without the heater it has nothing to do again
                  helper.setBlock(HEATER_X, HEATER_Y, HEATER_Z, Blocks.AIR);
              })
              .thenWaitUntil(() -> assertSleeping(helper, CASING_X, CASING_Y, CASING_Z, true))
              //Break a casing: the others have to notice that the tower is gone
              .thenExecute(() -> helper.setBlock(4, 1, 2, Blocks.AIR))
              .thenWaitUntil(() -> {
                  helper.assertTrue(!casing(helper, CASING_X, CASING_Y, CASING_Z).getMultiblock().isFormed(), "Tower is still formed");
                  assertSleeping(helper, CASING_X, CASING_Y, CASING_Z, false);
              })
              .thenExecute(() -> helper.setBlock(4, 1, 2, MekanismBlocks.THERMAL_EVAPORATION_BLOCK.defaultState()))
              .thenWaitUntil(() -> {
                  helper.assertTrue(casing(helper, CASING_X, CASING_Y, CASING_Z).getMultiblock().isFormed(), "Tower did not form again");
                  assertSleeping(helper, CASING_X, CASING_Y, CASING_Z, true);
                  assertSleeping(helper, 4, 1, 2, true);
              })
              .thenSucceed()
        );
    }

    private static TileEntityThermalEvaporationBlock casing(MekGameTestHelper helper, int x, int y, int z) {
        return helper.getBlockEntity(x, y, z, TileEntityThermalEvaporationBlock.class);
    }

    private static void assertSleeping(MekGameTestHelper helper, int x, int y, int z, boolean sleeping) {
        helper.assertTrue(casing(helper, x, y, z).isTickerRemoved() == sleeping, "Casing " + x + " " + y + " " + z + (sleeping ? " still ticks" : " does not tick"));
    }

    private static StructureTemplateBuilder tower() {
        StructureTemplateBuilder builder = StructureTemplateBuilder.withSize(6, 4, 6);
        BlockState casing = MekanismBlocks.THERMAL_EVAPORATION_BLOCK.defaultState();
        for (int x = 1; x <= 4; x++) {
            for (int z = 1; z <= 4; z++) {
                boolean wall = x == 1 || x == 4 || z == 1 || z == 4;
                for (int y = 0; y <= 2; y++) {
                    if (y == 0 || wall) {
                        builder.set(x, y, z, casing);
                    }
                }
            }
        }
        builder.set(2, 1, 1, MekanismBlocks.THERMAL_EVAPORATION_CONTROLLER.defaultState());
        return builder;
    }
}
