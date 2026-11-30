package dev.otectus.mcacrime.compat.townstead;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * An in-memory stand-in for Townstead's {@code api.v1}, generated from {@link TownsteadV1Binding#MANIFEST}
 * itself, in a class loader of its own.
 *
 * <p>Generated rather than written as test sources on purpose: classes named
 * {@code com.aetherianartificer.townstead.api.v1.*} on the test class path would shadow the real jar in
 * the probe's parent-first loader and turn the real-jar probes into tests of this fake. Every v1 type is
 * an interface here (records included, read only through accessors exactly as the contract says), and
 * every instance is a {@link Proxy}, so a test decides each answer.
 */
public final class FakeTownsteadV1 {

    private static final String V1_INTERNAL = TownsteadV1Binding.V1.replace('.', '/');

    /** What {@code TownsteadApiV1.get()} hands out. */
    static volatile Object api;

    /** When set, {@code TownsteadApiV1.get()} throws instead, as a missing implementation does. */
    static volatile boolean throwOnGet;

    private FakeTownsteadV1() {
    }

    /** Called by the generated {@code TownsteadApiV1.get()}. */
    public static Object api() {
        if (throwOnGet) {
            throw new IllegalStateException("Townstead API implementation is missing");
        }
        return api;
    }

    /** The generated surface. */
    static final class Surface {
        final ClassLoader loader;

        Surface(ClassLoader loader) {
            this.loader = loader;
        }

        Class<?> type(String relative) throws ClassNotFoundException {
            return Class.forName(TownsteadV1Binding.V1 + relative, false, loader);
        }

        /** A proxy of one v1 interface, answering by method name and falling back to type defaults. */
        Object proxy(String relative, Map<String, Function<Object[], Object>> answers, List<Method> calls)
                throws ClassNotFoundException {
            Class<?> type = type(relative);
            InvocationHandler handler = (self, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> self == args[0];
                        default -> relative + "@fake";
                    };
                }
                if (calls != null) {
                    calls.add(method);
                }
                Function<Object[], Object> answer = answers.get(method.getName());
                return answer != null ? answer.apply(args == null ? new Object[0] : args) : defaultFor(method.getReturnType());
            };
            return Proxy.newProxyInstance(loader, new Class<?>[] {type}, handler);
        }
    }

    static Object defaultFor(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == Optional.class) {
            return Optional.empty();
        }
        if (type == List.class) {
            return List.of();
        }
        if (type == Map.class) {
            return Map.of();
        }
        if (type == Set.class) {
            return Set.of();
        }
        if (type == java.util.OptionalLong.class) {
            return java.util.OptionalLong.empty();
        }
        return null;
    }

    /**
     * Generates every owner the manifest names, every v1 type a descriptor names, every event type the
     * subscriber asks for, and the extra overloads exact binding exists to tell apart.
     *
     * @param omit members to leave out, as {@code "Owner#name"} (e.g. {@code "TownsteadApiV1#events"})
     */
    static Surface build(Set<String> omit) {
        Map<String, List<String[]>> methods = new LinkedHashMap<>(); // owner -> [name, desc, static?]
        Set<String> types = new LinkedHashSet<>();
        for (TownsteadV1Binding.Member member : TownsteadV1Binding.MANIFEST) {
            types.add(member.owner());
            collect(types, member.returnSpec());
            member.parameterSpecs().forEach(spec -> collect(types, spec));
            if (omit.contains(member.owner() + "#" + member.name())) {
                continue;
            }
            methods.computeIfAbsent(member.owner(), ignored -> new ArrayList<>())
                    .add(new String[] {member.name(), descriptor(member), member.isStatic() ? "static" : ""});
        }
        // The overloads the manifest must not bind, so a wrong pick is observable.
        methods.computeIfAbsent("VillagesApi", ignored -> new ArrayList<>()).add(new String[] {"village",
                "(Lnet/minecraft/server/MinecraftServer;L" + V1_INTERNAL + "model/VillageId;)Ljava/util/Optional;", ""});
        methods.computeIfAbsent("PoliticsApi", ignored -> new ArrayList<>()).add(new String[] {"faction",
                "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;", ""});
        methods.computeIfAbsent("event.Subscription", ignored -> new ArrayList<>()).add(new String[] {"isActive", "()Z", ""});
        types.add("event.Subscription");
        types.add("event.TownsteadEvent");
        types.addAll(TownsteadV1Events.eventTypes().keySet());

        Map<String, byte[]> classes = new HashMap<>();
        for (String type : types) {
            String internal = V1_INTERNAL + type.replace('.', '/');
            String[] supers = type.equals("event.Subscription") ? new String[] {"java/lang/AutoCloseable"}
                    : type.startsWith("event.") && !type.equals("event.TownsteadEvent")
                    ? new String[] {V1_INTERNAL + "event/TownsteadEvent"} : null;
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE, internal, null,
                    "java/lang/Object", supers);
            for (String[] method : methods.getOrDefault(type, List.of())) {
                if (method[2].equals("static")) {
                    MethodVisitor code = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, method[0], method[1],
                            null, null);
                    code.visitCode();
                    code.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(FakeTownsteadV1.class), "api",
                            "()Ljava/lang/Object;", false);
                    code.visitTypeInsn(Opcodes.CHECKCAST, Type.getReturnType(method[1]).getInternalName());
                    code.visitInsn(Opcodes.ARETURN);
                    code.visitMaxs(1, 0);
                    code.visitEnd();
                } else {
                    writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, method[0], method[1], null, null)
                            .visitEnd();
                }
            }
            writer.visitEnd();
            classes.put((TownsteadV1Binding.V1 + type), writer.toByteArray());
        }
        return new Surface(new FixtureLoader(FakeTownsteadV1.class.getClassLoader(), classes));
    }

    private static void collect(Set<String> types, Object spec) {
        if (spec instanceof String relative) {
            types.add(relative);
        }
    }

    private static String descriptor(TownsteadV1Binding.Member member) {
        StringBuilder out = new StringBuilder("(");
        member.parameterSpecs().forEach(spec -> out.append(typeDescriptor(spec)));
        return out.append(')').append(typeDescriptor(member.returnSpec())).toString();
    }

    private static String typeDescriptor(Object spec) {
        if (spec instanceof Class<?> c) {
            return Type.getDescriptor(c);
        }
        return "L" + V1_INTERNAL + String.valueOf(spec).replace('.', '/') + ";";
    }

    /** Defines the generated classes; everything else is the test loader's. */
    private static final class FixtureLoader extends ClassLoader {
        private final Map<String, byte[]> classes;

        FixtureLoader(ClassLoader parent, Map<String, byte[]> classes) {
            super(parent);
            this.classes = classes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name);
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
