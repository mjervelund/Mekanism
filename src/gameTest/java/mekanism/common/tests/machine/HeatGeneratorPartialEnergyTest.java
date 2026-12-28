package mekanism.common.tests.machine;

import java.lang.reflect.Field;
import mekanism.common.capabilities.heat.BasicHeatCapacitor;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.generators.common.registries.GeneratorsBlocks;
import mekanism.generators.common.tile.TileEntityHeatGenerator;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "machine.heat_generator")
public class HeatGeneratorPartialEnergyTest {

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "A heat generator that makes less than 1 FE per tick keeps the fractions instead of dropping them (#8672).")
    public static void testKeepsFractions(final MekGameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.startSequence()
              .thenExecute(() -> helper.setBlock(pos, GeneratorsBlocks.HEAT_GENERATOR.defaultState()))
              .thenIdle(2)
              .thenExecute(() -> {
                  TileEntityHeatGenerator generator = helper.getBlockEntity(pos, TileEntityHeatGenerator.class);
                  double ambient = generator.getTemperature();
                  try (Transaction transaction = Transaction.openRoot()) {
                      long before = generator.energyContainer().getAmountAsLong();
                      for (int i = 0; i < 100; i++) {
                          //Hold the generator at 15 K above its surroundings: roughly 0.36 FE per tick at 300 K
                          double missing = ambient + 15 - generator.getTemperature();
                          capacitor(helper, generator).handleHeat(missing * TileEntityHeatGenerator.HEAT_CAPACITY, transaction);
                          generator.simulate(transaction);
                      }
                      long made = generator.energyContainer().getAmountAsLong() - before;
                      helper.assertTrue(made >= 20 && made <= 50, "Expected about 36 FE from 100 ticks at 15 K above ambient, got " + made);
                  }
              }).thenSucceed();
    }

    private static BasicHeatCapacitor capacitor(MekGameTestHelper helper, TileEntityHeatGenerator generator) {
        try {
            Field field = TileEntityHeatGenerator.class.getDeclaredField("heatCapacitor");
            field.setAccessible(true);
            return (BasicHeatCapacitor) field.get(generator);
        } catch (ReflectiveOperationException e) {
            throw helper.assertionException("Could not read the heat capacitor: " + e);
        }
    }
}
