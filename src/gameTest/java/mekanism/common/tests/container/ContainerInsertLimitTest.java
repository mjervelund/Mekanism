package mekanism.common.tests.container;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import mekanism.api.AutomationType;
import mekanism.api.fluid.IFluidTank;
import mekanism.api.resource.IMekanismResourceHandler;
import mekanism.common.capabilities.fluid.BasicFluidTank;
import mekanism.common.capabilities.proxy.ProxyResourceHandler;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.util.ResourceUtils;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;
import org.jspecify.annotations.Nullable;

@ForEachTest(groups = "container.insert_limit")
public class ContainerInsertLimitTest {

    //Note: Not in a constant, as the class gets loaded before resources can be created
    private static FluidResource water() {
        return FluidResource.of(Fluids.WATER);
    }

    private static FluidResource lava() {
        return FluidResource.of(Fluids.LAVA);
    }

    private static ResourceHandler<FluidResource> proxy(List<IFluidTank> tanks, @Nullable Direction side) {
        IMekanismResourceHandler<FluidResource, IFluidTank> handler = () -> tanks;
        return new ProxyResourceHandler<>(handler, side, s -> tanks);
    }

    private static void fill(MekGameTestHelper helper, IFluidTank tank, FluidResource resource, int amount) {
        if (amount > 0) {
            try (Transaction transaction = Transaction.openRoot()) {
                helper.assertValueEqual(tank.insert(resource, amount, transaction, AutomationType.INTERNAL), amount, "Inserted amount");
                transaction.commit();
            }
        }
    }

    private static int insertAll(ResourceHandler<FluidResource> handler) {
        try (Transaction transaction = Transaction.openRoot()) {
            return handler.insert(water(), Integer.MAX_VALUE, transaction);
        }
    }

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests the insert limit of proxied containers: Empty, partly filled, full, and other resource.")
    public static void limits(final MekGameTestHelper helper) {
        BasicFluidTank tank = BasicFluidTank.create(1_000, null);
        ResourceHandler<FluidResource> handler = proxy(List.of(tank), Direction.UP);
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(handler, water()), 1_000L, "Insert limit");
        fill(helper, tank, water(), 400);
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(handler, water()), 600L, "Insert limit");
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(handler, lava()), 0L, "Insert limit");
        fill(helper, tank, water(), 600);
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(handler, water()), 0L, "Insert limit");
        helper.assertValueEqual(insertAll(handler), 0, "Inserted amount");
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests the insert limit of proxied containers: Read only handlers take nothing, and nothing is claimed about handlers and tanks we do not know.")
    public static void unknown(final MekGameTestHelper helper) {
        BasicFluidTank tank = BasicFluidTank.create(1_000, null);
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(proxy(List.of(tank), null), water()), 0L, "Insert limit");
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(new Opaque(proxy(List.of(tank), Direction.UP)), water()), Long.MAX_VALUE, "Insert limit");
        IFluidTank voiding = new VoidingTank();
        fill(helper, voiding, water(), 1_000);
        helper.assertValueEqual(ProxyResourceHandler.getInsertLimit(proxy(List.of(voiding), Direction.UP), water()), Long.MAX_VALUE, "Insert limit");
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate
    @TestHolder(description = "Tests the insert limit of proxied containers: Random sets of tanks get the same amounts as when nothing is known about them.")
    public static void sameDistribution(final MekGameTestHelper helper) {
        Random random = new Random(27);
        for (int run = 0; run < 20_000; run++) {
            int count = 1 + random.nextInt(8);
            List<BasicFluidTank> known = new ArrayList<>(), unknown = new ArrayList<>();
            List<ResourceHandler<FluidResource>> withSpace = new ArrayList<>(), all = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int capacity = 1 + random.nextInt(2_000);
                int stored = switch (random.nextInt(3)) {
                    case 0 -> 0;
                    case 1 -> capacity;
                    default -> random.nextInt(capacity + 1);
                };
                FluidResource resource = random.nextInt(5) == 0 ? lava() : water();
                boolean output = random.nextInt(6) == 0;
                for (List<BasicFluidTank> tanks : List.of(known, unknown)) {
                    BasicFluidTank tank = output ? BasicFluidTank.output(capacity, null) : BasicFluidTank.create(capacity, null);
                    fill(helper, tank, resource, stored);
                    tanks.add(tank);
                }
                ResourceHandler<FluidResource> handler = proxy(List.of(known.getLast()), Direction.UP);
                long limit = ProxyResourceHandler.getInsertLimit(handler, water());
                helper.assertTrue(insertAll(handler) <= limit, "Accepted more than the limit in run " + run);
                if (limit > 0) {
                    withSpace.add(handler);
                }
                all.add(new Opaque(proxy(List.of(unknown.getLast()), Direction.UP)));
            }
            int amount = 1 + random.nextInt(8_000);
            long sentKnown = withSpace.isEmpty() ? 0 : emit(withSpace, amount);
            helper.assertValueEqual(sentKnown, emit(all, amount), "Amount sent in run " + run);
            for (int i = 0; i < count; i++) {
                //The rest after splitting evenly is less than one for each tank, and the order of the targets, which is not defined, decides who gets it
                helper.assertTrue(Math.abs(unknown.get(i).amountAsLong() - known.get(i).amountAsLong()) < count, "Different amount in tank " + i + " in run " + run);
            }
        }
        helper.succeed();
    }

    private static long emit(List<ResourceHandler<FluidResource>> handlers, int amount) {
        try (Transaction transaction = Transaction.openRoot()) {
            long sent = ResourceUtils.emit(handlers, water(), amount, transaction);
            transaction.commit();
            return sent;
        }
    }

    /// Accepts everything, also when it is full
    private static class VoidingTank extends BasicFluidTank {

        private VoidingTank() {
            super(1_000, (resource, type) -> true, (resource, type) -> true, resource -> true, null, null, null);
        }
    }

    /// Hides what kind of handler it is
    private record Opaque(ResourceHandler<FluidResource> handler) implements ResourceHandler<FluidResource> {

        @Override
        public int size() {
            return handler.size();
        }

        @Override
        public FluidResource getResource(int index) {
            return handler.getResource(index);
        }

        @Override
        public long getAmountAsLong(int index) {
            return handler.getAmountAsLong(index);
        }

        @Override
        public long getCapacityAsLong(int index, FluidResource resource) {
            return handler.getCapacityAsLong(index, resource);
        }

        @Override
        public boolean isValid(int index, FluidResource resource) {
            return handler.isValid(index, resource);
        }

        @Override
        public int insert(int index, FluidResource resource, int amount, TransactionContext transaction) {
            return handler.insert(index, resource, amount, transaction);
        }

        @Override
        public int insert(FluidResource resource, int amount, TransactionContext transaction) {
            return handler.insert(resource, amount, transaction);
        }

        @Override
        public int extract(int index, FluidResource resource, int amount, TransactionContext transaction) {
            return handler.extract(index, resource, amount, transaction);
        }
    }
}
