/*
 * MIT License
 *
 * Copyright (c) 2022 Fairy Project
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.fairyproject.bukkit.events;

import io.fairyproject.bukkit.FairyBukkitPlatform;
import io.fairyproject.bukkit.listener.RegisterAsListener;
import io.fairyproject.container.InjectableComponent;
import io.fairyproject.util.AccessUtil;
import lombok.RequiredArgsConstructor;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.RegisteredListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

@InjectableComponent
@RequiredArgsConstructor
@RegisterAsListener
public class GlobalEventListener implements Listener, EventExecutor {

    private final List<Consumer<Event>> listeners = new ArrayList<>();
    private final Set<Class<?>> eventTypes = ConcurrentHashMap.newKeySet();
    private final Set<HandlerList> handlerLists = Collections.newSetFromMap(new IdentityHashMap<>());

    public void addListener(Consumer<Event> listener) {
        this.listeners.add(listener);
    }

    public void listenTo(Class<? extends Event> eventType) {
        if (!this.eventTypes.add(eventType)) {
            return;
        }

        HandlerList handlerList = findHandlerList(eventType);
        if (handlerList == null) {
            return;
        }

        synchronized (this.handlerLists) {
            if (!this.handlerLists.add(handlerList)) {
                return;
            }
        }

        handlerList.register(new RegisteredListener(this, this, EventPriority.NORMAL, FairyBukkitPlatform.PLUGIN, false));
    }

    @Override
    public void execute(@NotNull Listener listener, @NotNull Event event) {
        this.onEventFired(event);
    }

    public void onEventFired(Event event) {
        for (Consumer<Event> listener : this.listeners) {
            listener.accept(event);
        }
    }

    private static @Nullable HandlerList findHandlerList(Class<?> eventType) {
        for (Class<?> type = eventType; type != null && type != Event.class && Event.class.isAssignableFrom(type); type = type.getSuperclass()) {
            Method method;
            try {
                method = type.getDeclaredMethod("getHandlerList");
            } catch (NoSuchMethodException ex) {
                continue;
            }

            try {
                return (HandlerList) AccessUtil.setAccessible(method).invoke(null);
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return null;
            }
        }
        return null;
    }

}
