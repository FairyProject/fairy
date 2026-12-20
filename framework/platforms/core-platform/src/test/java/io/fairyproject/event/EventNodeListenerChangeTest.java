package io.fairyproject.event;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class EventNodeListenerChangeTest {

    static class EventA implements Event {
    }

    static class EventB implements Event {
    }

    static class EventC implements Event {
    }

    static class RecordingNode extends EventNodeImpl<Event> {

        private final List<Class<?>> changed = new ArrayList<>();

        RecordingNode() {
            super("root", EventFilter.ALL, null);
        }

        @Override
        protected void invalidateEvent(Class<? extends Event> eventType) {
            super.invalidateEvent(eventType);
            this.changed.add(eventType);
        }
    }

    @Test
    public void rootIsToldAboutListenersAnywhereInItsTree() {
        RecordingNode root = new RecordingNode();

        EventNode<Event> child = EventNode.all("child");
        child.addListener(EventA.class, event -> {
        });
        root.addChild(child);

        EventNode<Event> grandChild = EventNode.all("grand-child");
        child.addChild(grandChild);
        grandChild.addListener(EventB.class, event -> {
        });

        Object owner = new Object();
        root.map(owner, EventFilter.from(Event.class, Object.class, event -> owner))
                .addListener(EventC.class, event -> {
                });

        assertTrue(root.changed.containsAll(Arrays.asList(EventA.class, EventB.class, EventC.class)), root.changed.toString());
    }

    @Test
    public void detachedNodeDoesNotReachTheRoot() {
        RecordingNode root = new RecordingNode();
        EventNode<Event> child = EventNode.all("child");
        root.addChild(child);
        root.removeChild(child);
        root.changed.clear();

        child.addListener(EventA.class, event -> {
        });

        assertEquals(0, root.changed.size());
    }

}
