package dash.modules;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Other names and skins. The server itself keeps the real name everywhere; only the list of players that goes to each player is changed on
 * its way. Works by the types of the game instead of their names, so it is the same on Paper, NeoForge and Fabric.
 */
public final class ModuleFaces {
    /** {@code name}: up to 16 letters for above the head; {@code shown}: the coloured name; value and signature of a skin or null. */
    public record Face(String real, String name, String shown, String value, String signature) {
    }

    private static final String HANDLER = "dash_names";
    private final Class<?> packet;
    private final Function<String, Object> component;
    private final Consumer<String> warn;
    private final Map<UUID, Face> faces = new ConcurrentHashMap<>();
    /** Players who see the real names. */
    private final Set<UUID> knowing = ConcurrentHashMap.newKeySet();
    private Constructor<?> maker;
    private Field entries;
    private boolean broken;

    /** {@code packet}: the class of the message with the players; {@code component} makes a text of the game. */
    public ModuleFaces(Class<?> packet, Function<String, Object> component, Consumer<String> warn) {
        this.packet = packet;
        this.component = component;
        this.warn = warn;
    }

    public Face get(UUID player) {
        return faces.get(player);
    }

    public Map<UUID, Face> all() {
        return faces;
    }

    /** True when something changed. */
    public boolean put(UUID player, Face face) {
        return face == null ? faces.remove(player) != null : !face.equals(faces.put(player, face));
    }

    /** Whether this player sees real names; true when that changed. */
    public boolean knows(UUID viewer, boolean yes) {
        return yes ? knowing.add(viewer) : knowing.remove(viewer);
    }

    public void forget(UUID player) {
        faces.remove(player);
        knowing.remove(player);
    }

    // ------------------------------------------------------------------ on the way to a player

    /** Finds the line to a player; {@code listener} is what the game sends messages with. */
    static Object channel(Object listener) throws ReflectiveOperationException {
        for (Class<?> c = listener.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType().getName().startsWith("java.")) {
                    continue;
                }
                for (Field inner : f.getType().getDeclaredFields()) {
                    if (inner.getType().getName().equals("io.netty.channel.Channel") && !Modifier.isStatic(inner.getModifiers())) {
                        f.setAccessible(true);
                        inner.setAccessible(true);
                        Object connection = f.get(listener);
                        return connection == null ? null : inner.get(connection);
                    }
                }
            }
        }
        throw new NoSuchFieldException("channel");
    }

    /** Starts to change what this player gets. */
    public void watch(UUID viewer, Object listener) {
        try {
            Object channel = channel(listener);
            if (channel == null) {
                return;
            }
            ClassLoader loader = channel.getClass().getClassLoader();
            Class<?> outbound = Class.forName("io.netty.channel.ChannelOutboundHandler", true, loader);
            Class<?> handlerType = Class.forName("io.netty.channel.ChannelHandler", true, loader);
            Class<?> context = Class.forName("io.netty.channel.ChannelHandlerContext", true, loader);
            Class<?> pipelineType = Class.forName("io.netty.channel.ChannelPipeline", true, loader);
            Object pipeline = Class.forName("io.netty.channel.Channel", true, loader).getMethod("pipeline").invoke(channel);
            Method get = pipelineType.getMethod("get", String.class);
            if (get.invoke(pipeline, HANDLER) != null || get.invoke(pipeline, "packet_handler") == null) {
                return;
            }
            Map<Method, Method> onward = new ConcurrentHashMap<>();
            InvocationHandler handler = (proxy, method, args) -> {
                String name = method.getName();
                if (method.getDeclaringClass() == Object.class) {
                    return name.equals("equals") ? (Object) (proxy == args[0]) : name.equals("hashCode") ? (Object) System.identityHashCode(proxy) : HANDLER;
                }
                if (name.equals("handlerAdded") || name.equals("handlerRemoved")) {
                    return null;
                }
                if (name.equals("write") && args[1] != null && args[1].getClass() == packet && !faces.isEmpty()) {
                    args[1] = changed(viewer, args[1]);
                }
                Method next = onward.get(method);
                if (next == null) {
                    Class<?>[] types = method.getParameterTypes();
                    next = context.getMethod(name.equals("exceptionCaught") ? "fireExceptionCaught" : name, java.util.Arrays.copyOfRange(types, 1, types.length));
                    onward.put(method, next);
                }
                try {
                    next.invoke(args[0], java.util.Arrays.copyOfRange(args, 1, args.length));
                } catch (InvocationTargetException ex) {
                    throw ex.getCause();
                }
                return null;
            };
            pipelineType.getMethod("addBefore", String.class, String.class, handlerType).invoke(pipeline, "packet_handler", HANDLER, Proxy.newProxyInstance(loader, new Class<?>[]{outbound}, handler));
        } catch (ReflectiveOperationException | RuntimeException ex) {
            broken(ex);
        }
    }

    public void unwatch(Object listener) {
        try {
            Object channel = channel(listener);
            if (channel != null) {
                ClassLoader loader = channel.getClass().getClassLoader();
                Class<?> pipelineType = Class.forName("io.netty.channel.ChannelPipeline", true, loader);
                Object pipeline = Class.forName("io.netty.channel.Channel", true, loader).getMethod("pipeline").invoke(channel);
                if (pipelineType.getMethod("get", String.class).invoke(pipeline, HANDLER) != null) {
                    pipelineType.getMethod("remove", String.class).invoke(pipeline, HANDLER);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            // the player is gone already
        }
    }

    private void broken(Throwable ex) {
        if (!broken) {
            broken = true;
            warn.accept("Other names and skins do not work on this server: " + ex);
        }
    }

    /** The same message with the other names; the message itself is never touched, because the game sends it to several players. */
    Object changed(UUID viewer, Object message) {
        try {
            if (entries == null) {
                for (Field f : packet.getDeclaredFields()) {
                    if (f.getType() == List.class && !Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        maker = packet.getDeclaredConstructor(EnumSet.class, Collection.class);
                        maker.setAccessible(true);
                        entries = f;
                    }
                }
            }
            List<?> before = (List<?>) entries.get(message);
            List<Object> after = new ArrayList<>(before.size());
            boolean change = false;
            for (Object entry : before) {
                Object now = entry(viewer, entry);
                change |= now != entry;
                after.add(now);
            }
            if (!change) {
                return message;
            }
            Object actions = null;
            for (Field f : packet.getDeclaredFields()) {
                if (f.getType() == EnumSet.class) {
                    f.setAccessible(true);
                    actions = f.get(message);
                }
            }
            Object out = maker.newInstance(actions, List.of());
            entries.set(out, after);
            return out;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            broken(ex);
            return message;
        }
    }

    private Object entry(UUID viewer, Object entry) throws ReflectiveOperationException {
        RecordComponent[] parts = entry.getClass().getRecordComponents();
        Object[] values = new Object[parts.length];
        Class<?>[] types = new Class<?>[parts.length];
        Face face = null;
        for (int i = 0; i < parts.length; i++) {
            types[i] = parts[i].getType();
            Method m = parts[i].getAccessor();
            m.setAccessible(true);
            values[i] = m.invoke(entry);
            if (face == null && values[i] instanceof UUID id) {
                face = faces.get(id);
                if (face == null || id.equals(viewer) && face.value() == null) {
                    return entry;
                }
            }
        }
        if (face == null) {
            return entry;
        }
        boolean knows = knowing.contains(viewer);
        for (int i = 0; i < parts.length; i++) {
            if (types[i].getName().equals("com.mojang.authlib.GameProfile") && values[i] != null) {
                values[i] = profile(values[i], knows ? null : face.name(), face.value(), face.signature());
            } else if (values[i] == null && knows && !face.shown().isEmpty() && types[i].isInstance(component.apply(""))) {
                values[i] = component.apply(face.shown() + " §8(" + face.real() + ")");
            }
        }
        Constructor<?> c = entry.getClass().getDeclaredConstructor(types);
        c.setAccessible(true);
        return c.newInstance(values);
    }

    /** A copy of a profile with another name or skin; null keeps what it has. Old versions of the library have a class, new ones a record. */
    static Object profile(Object before, String name, String value, String signature) throws ReflectiveOperationException {
        Class<?> type = before.getClass();
        boolean record = type.isRecord();
        UUID id = (UUID) type.getMethod(record ? "id" : "getId").invoke(before);
        String shown = name == null || name.isEmpty() ? (String) type.getMethod(record ? "name" : "getName").invoke(before) : name;
        Object properties = type.getMethod(record ? "properties" : "getProperties").invoke(before);
        ClassLoader loader = type.getClassLoader();
        Class<?> map = Class.forName("com.google.common.collect.Multimap", true, properties.getClass().getClassLoader());
        Object texture = value == null ? null : Class.forName("com.mojang.authlib.properties.Property", true, loader).getConstructor(String.class, String.class, String.class).newInstance("textures", value, signature);
        if (record) {
            Object own = properties;
            if (texture != null) {
                Object one = Class.forName("com.google.common.collect.ImmutableMultimap", true, map.getClassLoader()).getMethod("of", Object.class, Object.class).invoke(null, "textures", texture);
                own = properties.getClass().getConstructor(map).newInstance(one);
            }
            return type.getConstructor(UUID.class, String.class, properties.getClass()).newInstance(id, shown, own);
        }
        Object out = type.getConstructor(UUID.class, String.class).newInstance(id, shown);
        Object own = type.getMethod("getProperties").invoke(out);
        map.getMethod("putAll", map).invoke(own, properties);
        if (texture != null) {
            map.getMethod("removeAll", Object.class).invoke(own, "textures");
            map.getMethod("put", Object.class, Object.class).invoke(own, "textures", texture);
        }
        return out;
    }
}
