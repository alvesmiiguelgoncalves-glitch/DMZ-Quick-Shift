package com.quickshift;

import com.quickshift.server.QuickShiftServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public final class Net {
    private static final String PROTOCOL = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(QuickShiftMod.MODID, "main"),
            () -> PROTOCOL,
            NetworkRegistry.acceptMissingOr(PROTOCOL),
            NetworkRegistry.acceptMissingOr(PROTOCOL));

    private Net() {}

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, ModePacket.class, ModePacket::encode, ModePacket::decode,
                ModePacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, ActionPacket.class, ActionPacket::encode, ActionPacket::decode,
                ActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, OwnsPacket.class, OwnsPacket::encode, OwnsPacket::decode,
                OwnsPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** Turns quick mode on/off and sends the favorites list (the server validates everything again). */
    public static final class ModePacket {
        public final boolean enabled;
        public final List<Fav> favs;

        public ModePacket(boolean enabled, List<Fav> favs) {
            this.enabled = enabled;
            this.favs = favs;
        }

        public static void encode(ModePacket m, FriendlyByteBuf b) {
            b.writeBoolean(m.enabled);
            b.writeVarInt(m.favs.size());
            for (Fav f : m.favs) {
                b.writeUtf(f.group, 64);
                b.writeUtf(f.name, 64);
                b.writeBoolean(f.stack);
            }
        }

        public static ModePacket decode(FriendlyByteBuf b) {
            boolean enabled = b.readBoolean();
            int n = b.readVarInt();
            if (n < 0 || n > QuickShiftMod.HARD_MAX_FAVORITES) {
                throw new IllegalArgumentException("Quick Shift: too many favorites");
            }
            List<Fav> list = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String g = b.readUtf(64);
                String name = b.readUtf(64);
                boolean stack = b.readBoolean();
                list.add(new Fav(g, name, stack));
            }
            return new ModePacket(enabled, list);
        }

        public static void handle(ModePacket m, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> {
                ServerPlayer p = c.getSender();
                if (p != null) QuickShiftServer.setMode(p, m.enabled, m.favs);
            });
            c.setPacketHandled(true);
        }
    }

    /** Transform key (ASCEND) or descend key (DESCEND) pressed in quick mode. */
    public static final class ActionPacket {
        public static final byte ASCEND = 0;
        public static final byte DESCEND = 1;
        public static final byte BASE = 2;       // "Return to Base Form" key
        public final byte type;

        public ActionPacket(byte type) {
            this.type = type;
        }

        public static void encode(ActionPacket m, FriendlyByteBuf b) {
            b.writeByte(m.type);
        }

        public static ActionPacket decode(FriendlyByteBuf b) {
            return new ActionPacket(b.readByte());
        }

        public static void handle(ActionPacket m, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> {
                ServerPlayer p = c.getSender();
                if (p == null) return;
                if (m.type == ASCEND) QuickShiftServer.ascend(p);
                else if (m.type == DESCEND) QuickShiftServer.descend(p);
                else if (m.type == BASE) QuickShiftServer.returnToBase(p);
            });
            c.setPacketHandled(true);
        }
    }

    /** Server -> client: "does the addon own the transform key now?" (true) or "native DMZ does" (false). */
    public static final class OwnsPacket {
        public final boolean owns;

        public OwnsPacket(boolean owns) {
            this.owns = owns;
        }

        public static void encode(OwnsPacket m, FriendlyByteBuf b) {
            b.writeBoolean(m.owns);
        }

        public static OwnsPacket decode(FriendlyByteBuf b) {
            return new OwnsPacket(b.readBoolean());
        }

        public static void handle(OwnsPacket m, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> com.quickshift.client.ClientEvents.setOwnsAscend(m.owns)));
            c.setPacketHandled(true);
        }
    }
}
