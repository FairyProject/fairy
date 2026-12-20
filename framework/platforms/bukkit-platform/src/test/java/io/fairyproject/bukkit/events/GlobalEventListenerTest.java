package io.fairyproject.bukkit.events;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import io.fairyproject.bukkit.FairyBukkitPlatform;
import io.fairyproject.event.EventNode;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerLoginEvent;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalEventListenerTest {

    private ServerMock server;
    private GlobalEventListener eventListener;
    private BukkitEventNode eventNode;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        FairyBukkitPlatform.PLUGIN = MockBukkit.createMockPlugin();
        eventListener = new GlobalEventListener();
        eventNode = new BukkitEventNode(eventListener);
    }

    @AfterEach
    void tearDown() {
        HandlerList.unregisterAll(eventListener);
        MockBukkit.unmock();
    }

    @Test
    void registersOnlyWhereANodeListens() {
        eventNode.addListener(ParentEvent.class, event -> {
        });

        assertEquals(1, registrations(ParentEvent.getHandlerList()));
        assertEquals(0, registrations(UnusedEvent.getHandlerList()));
        assertEquals(0, registrations(PlayerLoginEvent.getHandlerList()));
        assertEquals(1, HandlerList.getHandlerLists().stream()
                .filter(handlerList -> registrations(handlerList) > 0)
                .count());
    }

    @Test
    void listenerAddedLaterInTheTreeIsRegistered() {
        EventNode<Event> child = EventNode.type("child", BukkitEventFilter.ALL);
        eventNode.addChild(child);
        assertEquals(0, registrations(ParentEvent.getHandlerList()));

        child.addListener(ParentEvent.class, event -> {
        });

        assertEquals(1, registrations(ParentEvent.getHandlerList()));
    }

    @Test
    void eventWithoutItsOwnHandlerListUsesItsParentsList() {
        AtomicInteger parentCalls = new AtomicInteger();
        AtomicInteger childCalls = new AtomicInteger();
        eventNode.addListener(ParentEvent.class, event -> parentCalls.incrementAndGet());
        eventNode.addListener(ChildEvent.class, event -> childCalls.incrementAndGet());

        server.getPluginManager().callEvent(new ParentEvent());
        server.getPluginManager().callEvent(new ChildEvent());

        assertEquals(1, registrations(ParentEvent.getHandlerList()));
        assertEquals(1, parentCalls.get());
        assertEquals(1, childCalls.get());
    }

    private long registrations(HandlerList handlerList) {
        return Arrays.stream(handlerList.getRegisteredListeners())
                .filter(registeredListener -> registeredListener.getListener() == eventListener)
                .count();
    }

    public static class ParentEvent extends Event {

        private static final HandlerList HANDLERS = new HandlerList();

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }

        @Override
        public @NotNull HandlerList getHandlers() {
            return HANDLERS;
        }
    }

    public static class ChildEvent extends ParentEvent {
    }

    public static class UnusedEvent extends Event {

        private static final HandlerList HANDLERS = new HandlerList();

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }

        @Override
        public @NotNull HandlerList getHandlers() {
            return HANDLERS;
        }
    }

}
