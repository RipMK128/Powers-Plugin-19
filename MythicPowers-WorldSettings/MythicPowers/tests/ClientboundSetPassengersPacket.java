package net.minecraft.network.protocol.game;

import java.util.ArrayList;
import java.util.List;

/** The server's message about who rides on whom, for the tests: it isn't in Paper's API, so the plugin asks for it by name. */
public final class ClientboundSetPassengersPacket {

    private final int vehicle;
    private final int[] passengers;

    public ClientboundSetPassengersPacket(Handle of) {
        vehicle = of.id;
        passengers = of.riders.clone();
    }

    public int vehicle() { return vehicle; }
    public int[] passengers() { return passengers; }

    /** What is behind a player: the server's own player. */
    public static final class Handle {
        public final int id;
        public int[] riders = {};
        public final Connection connection = new Connection();

        public Handle(int id) { this.id = id; }
    }

    public static final class Connection {
        public final List<ClientboundSetPassengersPacket> got = new ArrayList<>();

        public void send(ClientboundSetPassengersPacket packet) { got.add(packet); }
    }

    /** What the server's players have in common with the plugin's. */
    public interface Handled { Handle getHandle(); }
}
