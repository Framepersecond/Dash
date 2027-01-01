package dash.pumpkin;

import org.bukkit.Bukkit;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.List;

/**
 * Two gaps of the hidden Paper core on Pumpkin that stop other plugins, closed before those start. Nothing here runs elsewhere.
 * Kept apart from {@link Pumpkin}, because the class writer only exists on Paper.
 */
final class PumpkinCore {
    private static final String PROCESSOR = "net/minecraft/network/PacketProcessor";
    private static final String TICK_THREAD = "ca/spottedleaf/moonrise/common/util/TickThread";

    private PumpkinCore() {
    }

    /**
     * Paper finds its database drivers by itself, the core on Pumpkin does not: whoever asks first gets "No suitable driver", and so
     * does every plugin after that. They have to come from the core, a driver out of the Dash file is hidden from other plugins.
     */
    static void drivers() {
        for (String driver : List.of("org.sqlite.JDBC", "com.mysql.cj.jdbc.Driver")) {
            for (ClassLoader loader : new ClassLoader[]{Bukkit.class.getClassLoader(), Bukkit.getServer().getClass().getClassLoader(), PumpkinCore.class.getClassLoader()}) {
                try {
                    Class.forName(driver, true, loader);
                    break;
                } catch (ClassNotFoundException | LinkageError ignored) {
                    // not this one
                }
            }
        }
    }

    /**
     * Opening a menu while another one is open closes the old one through the packet handler, and that asks whether it runs on the
     * main thread. PatchBukkit answers the same question for the rest of Paper, but not here, so every second menu of a plugin
     * failed with RunningOnDifferentThreadException. This gives the handler the answer the rest of the server already gets.
     */
    static void menus() throws ReflectiveOperationException {
        Object server = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
        Class<?> type = Class.forName(PROCESSOR.replace('/', '.'), true, server.getClass().getClassLoader());
        Field field = null;
        for (Class<?> c = server.getClass(); c != null && field == null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() == type) {
                    field = f;
                }
            }
        }
        if (field == null) {
            throw new NoSuchFieldException("packet processor");
        }
        field.setAccessible(true);
        Class<?> fixed = MethodHandles.privateLookupIn(type, MethodHandles.lookup()).defineClass(processor());
        Thread main = (Thread) server.getClass().getMethod("getRunningThread").invoke(server);
        field.set(server, fixed.getConstructor(Thread.class).newInstance(main));
    }

    /** {@code class DashPacketProcessor extends PacketProcessor { boolean isSameThread() { return TickThread.isTickThread(); } }} */
    static byte[] processor() {
        ClassWriter out = new ClassWriter(0);
        out.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER, "net/minecraft/network/DashPacketProcessor", null, PROCESSOR, null);
        MethodVisitor make = out.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Thread;)V", null, null);
        make.visitCode();
        make.visitVarInsn(Opcodes.ALOAD, 0);
        make.visitVarInsn(Opcodes.ALOAD, 1);
        make.visitMethodInsn(Opcodes.INVOKESPECIAL, PROCESSOR, "<init>", "(Ljava/lang/Thread;)V", false);
        make.visitInsn(Opcodes.RETURN);
        make.visitMaxs(2, 2);
        make.visitEnd();
        MethodVisitor same = out.visitMethod(Opcodes.ACC_PUBLIC, "isSameThread", "()Z", null, null);
        same.visitCode();
        same.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_THREAD, "isTickThread", "()Z", false);
        same.visitInsn(Opcodes.IRETURN);
        same.visitMaxs(1, 1);
        same.visitEnd();
        out.visitEnd();
        return out.toByteArray();
    }
}
