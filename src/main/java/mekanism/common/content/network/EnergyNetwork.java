package mekanism.common.content.network;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mekanism.api.functions.ConstantPredicates;
import mekanism.api.math.MathUtils;
import mekanism.common.MekanismLang;
import mekanism.common.component.containers.type.ContainerType;
import mekanism.common.capabilities.energy.VariableCapacityEnergyContainer;
import mekanism.common.capabilities.proxy.ProxyEnergyHandler;
import mekanism.common.content.network.distribution.EnergyTransmitterSaveTarget;
import mekanism.common.content.network.transmitter.UniversalCable;
import mekanism.common.lib.distribution.CapacitySplit;
import mekanism.common.lib.transmitter.DynamicBufferedNetwork;
import mekanism.common.util.EmitUtils;
import mekanism.common.util.EnergyUtils;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

public class EnergyNetwork extends DynamicBufferedNetwork<EnergyHandler, EnergyNetwork, Long, UniversalCable> {

    //for emit utils
    @Nullable
    public static final Void ENERGY = null;

    public final VariableCapacityEnergyContainer energyContainer;
    private long prevTransferAmount = 0L;
    private final List<EnergyHandler> emitCandidates = new ArrayList<>();
    private int emitCandidatesVersion = -1;

    public EnergyNetwork(UUID networkID) {
        super(networkID);
        energyContainer = VariableCapacityEnergyContainer.create(this::getCapacity, ConstantPredicates.alwaysTrue(), ConstantPredicates.alwaysTrue(), this);
    }

    public EnergyNetwork(Collection<EnergyNetwork> networks) {
        this(UUID.randomUUID());
        adoptAllAndRegister(networks);
    }

    @Override
    protected void forceScaleUpdate() {
        if (!energyContainer.isEmpty() && getCapacity() > 0) {
            currentScale = (float) Math.min(1, energyContainer.getAmountAsLong() / (double) getCapacity());
        } else {
            currentScale = 0;
        }
    }

    @Override
    public List<UniversalCable> adoptTransmittersAndAcceptorsFrom(EnergyNetwork net) {
        long oldCapacity = getCapacity();
        List<UniversalCable> transmittersToUpdate = super.adoptTransmittersAndAcceptorsFrom(net);
        //Merge the energy scales
        long ourScale = currentScale == 0 ? 0L : (long) (oldCapacity * currentScale);
        long theirScale = net.currentScale == 0 ? 0L : (long) (net.getCapacity() * net.currentScale);
        long capacity = getCapacity();
        currentScale = (float) Math.min(1, capacity == 0L ? 0D : (ourScale + theirScale) / (double) capacity);
        if (!isClientSide() && !net.energyContainer.isEmpty()) {
            energyContainer.setEnergy(MathUtils.addClamped(energyContainer.getAmountAsLong(), net.getBuffer()), null);
            net.energyContainer.setEnergy(0, null);
        }
        return transmittersToUpdate;
    }

    @Override
    public Long getBuffer() {
        return energyContainer.getAmountAsLong();
    }

    @Override
    public void absorbBuffer(UniversalCable transmitter, TransactionContext transaction) {
        long energy = transmitter.releaseShare();
        if (energy > 0) {
            energyContainer.setEnergy(MathUtils.addClamped(energyContainer.getAmountAsLong(), energy), transaction);
        }
    }

    @Override
    public void clampBuffer() {
        ContainerType.ENERGY.clampContents(energyContainer, null);
    }

    @Override
    protected void updateSaveShares(@Nullable UniversalCable triggerTransmitter, TransactionContext transaction) {
        super.updateSaveShares(triggerTransmitter, transaction);
        if (!isEmpty()) {
            Collection<UniversalCable> transmitters = getTransmittersForShares();
            EnergyTransmitterSaveTarget saveTarget = new EnergyTransmitterSaveTarget(transmitters.size());
            for (UniversalCable transmitter : transmitters) {
                saveTarget.addHandler(transmitter.startNewSaveShare(transaction));
            }
            EmitUtils.sendToAcceptors(saveTarget, energyContainer.getAmountAsLong(), ENERGY, transaction);
        }
    }

    @Override
    public boolean limitsSaveDirtying() {
        return true;
    }

    @Override
    protected long getSaveMarkAmount() {
        return energyContainer.getAmountAsLong();
    }

    @Override
    protected boolean updateSaveSharesDirect(@Nullable UniversalCable triggerTransmitter) {
        if (!isEmpty()) {
            Collection<UniversalCable> transmitters = getTransmittersForShares();
            long[] capacities = new long[transmitters.size()];
            int i = 0;
            for (UniversalCable transmitter : transmitters) {
                capacities[i++] = transmitter.getCapacity();
            }
            long[] shares = CapacitySplit.split(capacities, energyContainer.getAmountAsLong());
            i = 0;
            for (UniversalCable transmitter : transmitters) {
                transmitter.setSaveShare(shares[i++]);
            }
        }
        return true;
    }

    @Override
    protected boolean keepsNetworkOnRemoval() {
        return true;
    }

    @Override
    protected void takeSharesOfLeavingTransmitters(List<UniversalCable> leaving) {
        //The same shares invalidating the network gives them: split the energy over all transmitters still here (see removeInvalid)
        clampBuffer();
        Collection<UniversalCable> transmitters = getTransmittersForShares();
        long[] capacities = new long[transmitters.size()];
        int i = 0;
        for (UniversalCable transmitter : transmitters) {
            capacities[i++] = transmitter.getCapacity();
        }
        long[] shares = CapacitySplit.split(capacities, energyContainer.getAmountAsLong());
        Set<UniversalCable> leavingSet = new ReferenceOpenHashSet<>(leaving);
        i = 0;
        for (UniversalCable transmitter : transmitters) {
            if (leavingSet.contains(transmitter)) {
                transmitter.setSaveShare(shares[i]);
            }
            i++;
        }
        for (UniversalCable transmitter : leaving) {
            transmitter.takeShare(null);
        }
    }

    protected void tickEmit() {
        if (energyContainer.isEmpty()) {
            prevTransferAmount = 0;
        } else {
            try (Transaction transaction = Transaction.openRoot()) {
                long current = energyContainer.getAmountAsLong();
                prevTransferAmount = tickEmit(current, transaction);
                energyContainer.setEnergy(current - prevTransferAmount, transaction);
                transaction.commit();
            }
        }
    }

    private long tickEmit(long amountToSend, TransactionContext transaction) {
        List<EnergyHandler> targets = null;
        for (EnergyHandler acceptor : getEmitCandidates()) {
            if (acceptor instanceof ProxyEnergyHandler proxy && (proxy.getInsertLimit() == 0 || proxy.cannotInsert())) {
                //Skip handlers that are full (checked first, most machines are) or that currently accept no energy from this side: they would take nothing,
                // but each would still cost a transaction (and a stack walk in NeoForge) per network per tick
                continue;
            }
            if (targets == null) {
                //Lazily initialize the list of targets, which allows us to also skip attempting to start emitting
                targets = new ArrayList<>();
            }
            //Note: We add the target regardless of if we can insert into it, as it skips the extra check,
            // and sendToAcceptors needs to calculate if the target can accept anyway
            targets.add(acceptor);
        }
        return targets == null ? 0 : EnergyUtils.emit(targets, amountToSend, transaction);
    }

    /// The acceptors this network may emit to, in acceptor cache order, without the handlers that never accept energy (generators). Rebuilt when the
    /// acceptors change, so the generators next to the cables are not visited every tick.
    private List<EnergyHandler> getEmitCandidates() {
        int version = acceptorCache.getVersion();
        if (emitCandidatesVersion != version) {
            emitCandidates.clear();
            for (Map<Direction, EnergyHandler> acceptors : acceptorCache.getAcceptorValues()) {
                for (EnergyHandler acceptor : acceptors.values()) {
                    if (!(acceptor instanceof ProxyEnergyHandler proxy && proxy.neverInserts())) {
                        emitCandidates.add(acceptor);
                    }
                }
            }
            emitCandidatesVersion = version;
        }
        return emitCandidates;
    }

    @Override
    public String toString() {
        return "[EnergyNetwork] " + transmittersSize() + " transmitters, " + getAcceptorCount() + " acceptors.";
    }

    @Override
    public void onUpdate() {
        super.onUpdate();
        if (needsUpdate) {
            NeoForge.EVENT_BUS.post(new EnergyTransferEvent(this));
            needsUpdate = false;
        }
        tickEmit();
    }

    @Override
    protected float computeContentScale() {
        float scale = (float) ContainerType.ENERGY.divideToLevel(energyContainer);
        float ret = Math.max(currentScale, scale);
        if (prevTransferAmount != 0 && ret < 1) {
            ret = Math.min(1, ret + 0.02F);
        } else if (prevTransferAmount == 0L && ret > 0) {
            ret = Math.max(scale, ret - 0.02F);
        }
        return ret;
    }

    @Override
    public Component getNeededInfo() {
        return EnergyDisplay.of(energyContainer.getNeededAsLong()).getTextComponent();
    }

    @Override
    public Component getStoredInfo() {
        return EnergyDisplay.of(energyContainer.getAmountAsLong()).getTextComponent();
    }

    @Override
    public Component getFlowInfo() {
        return MekanismLang.GENERIC_PER_TICK.translate(EnergyDisplay.of(prevTransferAmount));
    }

    @Override
    public Component getTextComponent() {
        return MekanismLang.NETWORK_DESCRIPTION.translate(MekanismLang.ENERGY_NETWORK, transmittersSize(), getAcceptorCount());
    }

    public static class EnergyTransferEvent extends TransferEvent<EnergyNetwork> {

        public EnergyTransferEvent(EnergyNetwork network) {
            super(network);
        }
    }
}