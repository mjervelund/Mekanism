package mekanism.common.capabilities.proxy;

import java.util.List;
import mekanism.api.AutomationType;
import mekanism.api.chemical.BasicChemicalTank;
import mekanism.api.resource.BasicResourceContainer;
import mekanism.api.resource.IMekanismResourceHandler;
import mekanism.api.resource.IResourceContainer;
import mekanism.common.capabilities.chemical.VariableCapacityChemicalTank;
import mekanism.common.capabilities.fluid.BasicFluidTank;
import mekanism.common.capabilities.fluid.VariableCapacityFluidTank;
import mekanism.common.capabilities.holder.container.IContainerHolder;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.resource.Resource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

public class ProxyResourceHandler<RESOURCE extends Resource, CONTAINER extends IResourceContainer<RESOURCE>> extends ProxyHandler<IContainerHolder<CONTAINER>> implements ResourceHandler<RESOURCE> {

    private final IMekanismResourceHandler<RESOURCE, CONTAINER> handler;

    public ProxyResourceHandler(IMekanismResourceHandler<RESOURCE, CONTAINER> handler, @Nullable Direction side, IContainerHolder<CONTAINER> holder) {
        super(side, holder);
        this.handler = handler;
    }

    /// {@return the most of the given resource that an insert into the given handler can add right now; `Long.MAX_VALUE` if unknown}
    ///
    /// This only reads the contents of the containers, so it is a cheap way to find handlers that would accept nothing (`0`) or cannot use up their share. The containers
    /// may still accept less, for example because the resource is not valid for them.
    public static <RESOURCE extends Resource> long getInsertLimit(ResourceHandler<RESOURCE> handler, RESOURCE resource) {
        return handler instanceof ProxyResourceHandler<RESOURCE, ?> proxy ? proxy.getInsertLimit(resource) : Long.MAX_VALUE;
    }

    private long getInsertLimit(RESOURCE resource) {
        if (readOnly) {
            return 0;
        }
        List<CONTAINER> containers = handler.getContainers();
        long limit = 0;
        //noinspection ForLoopReplaceableByForEach - Runs for every acceptor of every network every tick
        for (int i = 0, size = containers.size(); i < size; i++) {
            CONTAINER container = containers.get(i);
            Class<?> type = container.getClass();
            if (type != BasicChemicalTank.class && type != BasicFluidTank.class && type != VariableCapacityChemicalTank.class && type != VariableCapacityFluidTank.class) {
                //Exact classes only: a subclass may accept more than it has space for, for example by voiding the excess or passing it on
                return Long.MAX_VALUE;
            }
            limit += ((BasicResourceContainer<RESOURCE>) container).getInsertLimit(resource);
            if (limit < 0) {
                //Overflow
                return Long.MAX_VALUE;
            }
        }
        return limit;
    }

    public List<CONTAINER> getProxiedContainers() {
        return handler.getContainers();
    }

    @Override
    public int size() {
        return handler.size();
    }

    @Override
    public RESOURCE getResource(int index) {
        return handler.getResource(index);
    }

    @Override
    public long getAmountAsLong(int index) {
        return handler.getAmountAsLong(index);
    }

    @Override
    public long getCapacityAsLong(int index, RESOURCE resource) {
        return handler.getCapacityAsLong(index, resource);
    }

    @Override
    public boolean isValid(int index, RESOURCE resource) {
        return handler.isValid(index, resource);
    }

    @Override
    public int insert(int index, RESOURCE resource, int amount, TransactionContext transaction) {
        return readOnlyInsert() ? 0 : handler.insert(index, resource, amount, transaction, AutomationType.handler(side));
    }

    @Override
    public int insert(RESOURCE resource, int amount, TransactionContext transaction) {
        return readOnlyInsert() ? 0 : handler.insert(resource, amount, transaction, AutomationType.handler(side));
    }

    @Override
    public int extract(int index, RESOURCE resource, int amount, TransactionContext transaction) {
        return readOnlyExtract() ? 0 : handler.extract(index, resource, amount, transaction, AutomationType.handler(side));
    }

    @Override
    public int extract(RESOURCE resource, int amount, TransactionContext transaction) {
        return readOnlyExtract() ? 0 : handler.extract(resource, amount, transaction, AutomationType.handler(side));
    }
}