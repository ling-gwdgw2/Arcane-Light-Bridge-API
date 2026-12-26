// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Offline ASM Bytecode Link &amp; Dedicated-Server Dist-Safety Verifier for Arcane Light Bridge.
 *
 * <p>Verifies every class, superclass, interface, method reference, field reference, and
 * {@code invokedynamic} handle across NeoForge (Mojmap), Forge (SRG), and Fabric (Intermediary)
 * against the real target runtime dependency JARs.
 */
public final class AlbBytecodeVerifier {

    private static final String[] STRICT_PREFIXES = {
            "com/frierenflight/",
            "net/minecraft/",
            "com/mojang/",
            "net/neoforged/",
            "net/minecraftforge/",
            "net/fabricmc/",
            "com/terraformersmc/",
            "org/joml/",
            "org/lwjgl/",
            "java/",
            "javax/"
    };

    private static final String[] CLIENT_ONLY_REFS = {
            "net/minecraft/client/",
            "com/mojang/blaze3d/",
            "org/lwjgl/",
            "net/neoforged/neoforge/client/",
            "net/minecraftforge/client/",
            "net/fabricmc/fabric/api/client/",
            "com/terraformersmc/modmenu/"
    };

    private static final Set<String> SIG_POLY_OWNERS = Set.of(
            "java/lang/invoke/MethodHandle",
            "java/lang/invoke/VarHandle"
    );

    private static final class ClassInfo {
        final String name;
        String superName;
        final List<String> interfaces = new ArrayList<>();
        final Set<String> methods = new HashSet<>(); // name + desc
        final Set<String> fields = new HashSet<>();  // name + ":" + desc
        boolean fromNamedMcJar;

        ClassInfo(String name) {
            this.name = name;
        }
    }

    private static final class SrgMappings {
        final Map<String, Map<String, String>> namedMethodToSrg = new HashMap<>();
        final Map<String, Map<String, String>> namedFieldToSrg = new HashMap<>();
    }

    private final Map<String, ClassInfo> index = new HashMap<>();
    private final Set<String> missingJdkLookups = new HashSet<>();
    private final List<String> errors = new ArrayList<>();
    private final Set<String> unindexedExternalOwners = new LinkedHashSet<>();

    private int checkedClasses = 0;
    private int checkedServerSafeClasses = 0;
    private int checkedMethodRefs = 0;
    private int checkedFieldRefs = 0;

    public static void main(String[] args) throws Exception {
        String target = null;
        String modJar = null;
        List<Path> libsDirs = new ArrayList<>();
        List<Path> depJars = new ArrayList<>();
        Path srgPath = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--target" -> target = args[++i];
                case "--mod-jar" -> modJar = args[++i];
                case "--libs-dir" -> libsDirs.add(Path.of(args[++i]));
                case "--dep-jar" -> depJars.add(Path.of(args[++i]));
                case "--srg-mappings" -> srgPath = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }
        if (target == null || modJar == null || (libsDirs.isEmpty() && depJars.isEmpty())) {
            System.err.println("Usage: AlbBytecodeVerifier --target <neoforge|forge|fabric> --mod-jar <jar> [--libs-dir <dir>]... [--dep-jar <jar>]... [--srg-mappings <tiny>]");
            System.exit(2);
        }

        AlbBytecodeVerifier verifier = new AlbBytecodeVerifier();
        boolean ok = verifier.run(target, Path.of(modJar), libsDirs, depJars, srgPath);
        System.exit(ok ? 0 : 1);
    }

    private boolean run(
            String target, Path modJar, List<Path> libsDirs, List<Path> explicitJars, Path srgPath
    ) throws Exception {
        SrgMappings srg = (srgPath != null) ? loadTinyV2SrgMappings(srgPath) : null;

        List<File> allDeps = new ArrayList<>();
        for (Path p : explicitJars) {
            if (Files.isRegularFile(p)) {
                allDeps.add(p.toFile());
            }
        }
        for (Path dir : libsDirs) {
            File[] raw = dir.toFile().listFiles((d, name) -> name.toLowerCase().endsWith(".jar"));
            if (raw != null) {
                allDeps.addAll(Arrays.asList(raw));
            }
        }
        sortDependencyJars(target, allDeps);

        for (File jar : allDeps) {
            boolean isNamedMc = "forge".equals(target) && jar.getName().equals("forge-1.20.1-minecraft-merged.jar");
            indexJar(jar.toPath(), isNamedMc, false);
        }

        if (srg != null) {
            remapNamedMcClassesToSrg(srg);
        }

        List<ClassNode> modClasses = indexJar(modJar, false, true);
        for (ClassNode cn : modClasses) {
            verifyModClass(cn);
            verifyDistSafety(target, cn);
        }

        if (errors.isEmpty()) {
            System.out.printf(
                    "OK: Verified %d classes (%d server-safe), %d method refs, %d field refs (0 broken links; %d unindexed non-core owners)%n",
                    checkedClasses, checkedServerSafeClasses, checkedMethodRefs, checkedFieldRefs, unindexedExternalOwners.size());
            return true;
        }
        System.out.printf("FAIL: %d bytecode link/dist error(s) across %d classes:%n", errors.size(), checkedClasses);
        int limit = Math.min(errors.size(), 30);
        for (int i = 0; i < limit; i++) {
            System.out.println("  - " + errors.get(i));
        }
        if (errors.size() > limit) {
            System.out.printf("  ... and %d more error(s).%n", errors.size() - limit);
        }
        return false;
    }

    private static void sortDependencyJars(String target, List<File> jars) {
        jars.sort(Comparator.comparingInt((File f) -> {
            String n = f.getName().toLowerCase();
            if ("neoforge".equals(target)) {
                if (n.contains("neoforge-") && n.endsWith("-client.jar")) return 0;
                if (n.contains("neoforge-") && n.endsWith("-universal.jar")) return 1;
                if (n.startsWith("client-")) return 2;
                return 3;
            }
            if ("forge".equals(target)) {
                if (n.equals("forge-1.20.1-minecraft-merged.jar")) return 10;
                if (n.equals("forge-universal.jar")) return 0;
                return 2;
            }
            // Fabric: load Fabric API / Loader first, then intermediary MC client JAR
            if (n.startsWith("fabric-")) return 0;
            if (n.startsWith("client-")) return 1;
            return 2;
        }).thenComparing(File::getName));
    }

    private List<ClassNode> indexJar(Path jarPath, boolean isNamedMc, boolean collectNodes) throws IOException {
        List<ClassNode> collected = collectNodes ? new ArrayList<>() : Collections.emptyList();
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/") || name.endsWith("module-info.class")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    ClassReader reader = new ClassReader(in.readAllBytes());
                    ClassNode cn = new ClassNode();
                    int flags = collectNodes ? 0 : (ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    reader.accept(cn, flags);
                    if (collectNodes) {
                        collected.add(cn);
                    }
                    registerClassNode(cn, isNamedMc);
                }
            }
        }
        return collected;
    }

    private void registerClassNode(ClassNode cn, boolean isNamedMc) {
        ClassInfo existing = index.get(cn.name);
        if (existing != null) {
            if (!isNamedMc) {
                for (MethodNode m : cn.methods) existing.methods.add(m.name + m.desc);
                for (FieldNode f : cn.fields) existing.fields.add(f.name + ":" + f.desc);
                if (existing.superName == null && cn.superName != null) existing.superName = cn.superName;
                if (cn.interfaces != null) {
                    for (String itf : cn.interfaces) {
                        if (!existing.interfaces.contains(itf)) existing.interfaces.add(itf);
                    }
                }
            }
            return;
        }
        ClassInfo info = new ClassInfo(cn.name);
        info.superName = cn.superName;
        if (cn.interfaces != null) info.interfaces.addAll(cn.interfaces);
        info.fromNamedMcJar = isNamedMc;
        for (MethodNode m : cn.methods) info.methods.add(m.name + m.desc);
        for (FieldNode f : cn.fields) info.fields.add(f.name + ":" + f.desc);
        index.put(cn.name, info);
    }

    private ClassInfo resolveClass(String internalName) {
        if (internalName == null) return null;
        if (internalName.startsWith("[")) internalName = "java/lang/Object";
        ClassInfo info = index.get(internalName);
        if (info != null) return info;
        if (missingJdkLookups.contains(internalName)) return null;
        try (InputStream in = ClassLoader.getSystemResourceAsStream(internalName + ".class")) {
            if (in == null) {
                missingJdkLookups.add(internalName);
                return null;
            }
            ClassReader reader = new ClassReader(in.readAllBytes());
            ClassNode cn = new ClassNode();
            reader.accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            registerClassNode(cn, false);
            return index.get(internalName);
        } catch (IOException ex) {
            missingJdkLookups.add(internalName);
            return null;
        }
    }

    private static boolean isStrictOwner(String owner) {
        if (owner == null || owner.startsWith("[")) return false;
        for (String prefix : STRICT_PREFIXES) {
            if (owner.startsWith(prefix)) return true;
        }
        return false;
    }

    private boolean hasMethodInHierarchy(String owner, String name, String desc) {
        if (SIG_POLY_OWNERS.contains(owner)) return true;
        if (owner.startsWith("[")) return hasMethodInHierarchy("java/lang/Object", name, desc);
        String key = name + desc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            if (cur == null || !visited.add(cur)) continue;
            ClassInfo info = resolveClass(cur);
            if (info == null) {
                if (!isStrictOwner(cur)) {
                    unindexedExternalOwners.add(cur);
                    return true;
                }
                continue;
            }
            if (info.methods.contains(key)) return true;
            if (info.superName != null) queue.add(info.superName);
            queue.addAll(info.interfaces);
        }
        return false;
    }

    private boolean hasFieldInHierarchy(String owner, String name, String desc) {
        String key = name + ":" + desc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            if (cur == null || !visited.add(cur)) continue;
            ClassInfo info = resolveClass(cur);
            if (info == null) {
                if (!isStrictOwner(cur)) {
                    unindexedExternalOwners.add(cur);
                    return true;
                }
                continue;
            }
            if (info.fields.contains(key)) return true;
            if (info.superName != null) queue.add(info.superName);
            queue.addAll(info.interfaces);
        }
        return false;
    }

    private void checkTypeExists(String ctx, Type type) {
        if (type == null) return;
        if (type.getSort() == Type.ARRAY) {
            checkTypeExists(ctx, type.getElementType());
            return;
        }
        if (type.getSort() == Type.OBJECT) {
            String internal = type.getInternalName();
            if (resolveClass(internal) == null) {
                if (isStrictOwner(internal)) {
                    errors.add(ctx + ": missing referenced class " + internal);
                } else {
                    unindexedExternalOwners.add(internal);
                }
            }
        }
    }

    private void verifyModClass(ClassNode cn) {
        checkedClasses++;
        if (cn.superName != null && resolveClass(cn.superName) == null && isStrictOwner(cn.superName)) {
            errors.add(cn.name + ": missing superclass " + cn.superName);
        }
        if (cn.interfaces != null) {
            for (String itf : cn.interfaces) {
                if (resolveClass(itf) == null && isStrictOwner(itf)) {
                    errors.add(cn.name + ": missing interface " + itf);
                }
            }
        }
        for (MethodNode mn : cn.methods) {
            String ctx = cn.name + "#" + mn.name + mn.desc;
            if (mn.tryCatchBlocks != null) {
                for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                    if (tcb.type != null && resolveClass(tcb.type) == null && isStrictOwner(tcb.type)) {
                        errors.add(ctx + ": missing catch type " + tcb.type);
                    }
                }
            }
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min) {
                    checkedMethodRefs++;
                    String owner = min.owner;
                    if (!owner.startsWith("[")) {
                        if (resolveClass(owner) == null) {
                            if (isStrictOwner(owner)) {
                                errors.add(ctx + ": missing method owner " + owner + "." + min.name + min.desc);
                            } else {
                                unindexedExternalOwners.add(owner);
                            }
                            continue;
                        }
                        if (!hasMethodInHierarchy(owner, min.name, min.desc)) {
                            errors.add(ctx + ": missing method " + owner + "." + min.name + min.desc);
                        }
                    }
                } else if (insn instanceof FieldInsnNode fin) {
                    checkedFieldRefs++;
                    String owner = fin.owner;
                    if (resolveClass(owner) == null) {
                        if (isStrictOwner(owner)) {
                            errors.add(ctx + ": missing field owner " + owner + "." + fin.name + ":" + fin.desc);
                        } else {
                            unindexedExternalOwners.add(owner);
                        }
                        continue;
                    }
                    if (!hasFieldInHierarchy(owner, fin.name, fin.desc)) {
                        errors.add(ctx + ": missing field " + owner + "." + fin.name + ":" + fin.desc);
                    }
                } else if (insn instanceof TypeInsnNode tin) {
                    Type t = tin.desc.startsWith("[") ? Type.getType(tin.desc) : Type.getObjectType(tin.desc);
                    checkTypeExists(ctx, t);
                } else if (insn instanceof MultiANewArrayInsnNode man) {
                    checkTypeExists(ctx, Type.getType(man.desc));
                } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type t) {
                    checkTypeExists(ctx, t);
                } else if (insn instanceof InvokeDynamicInsnNode indy) {
                    if (indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h) {
                                boolean isFieldHandle = h.getTag() >= Opcodes.H_GETFIELD
                                        && h.getTag() <= Opcodes.H_PUTSTATIC;
                                if (isFieldHandle) {
                                    checkedFieldRefs++;
                                } else {
                                    checkedMethodRefs++;
                                }
                                if (resolveClass(h.getOwner()) == null) {
                                    if (isStrictOwner(h.getOwner())) {
                                        errors.add(ctx + ": missing invokedynamic owner " + h.getOwner() + "." + h.getName() + h.getDesc());
                                    }
                                } else if (isFieldHandle) {
                                    if (!hasFieldInHierarchy(h.getOwner(), h.getName(), h.getDesc())) {
                                        errors.add(ctx + ": missing invokedynamic field target " + h.getOwner() + "." + h.getName() + ":" + h.getDesc());
                                    }
                                } else if (!hasMethodInHierarchy(h.getOwner(), h.getName(), h.getDesc())) {
                                    errors.add(ctx + ": missing invokedynamic target " + h.getOwner() + "." + h.getName() + h.getDesc());
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean isClientOnlyModClass(String target, String name) {
        if ("fabric".equals(target)) {
            // Fabric declares "environment": "client", so fabric/* entrypoint classes are client-only;
            // still strictly enforce pure-Java server-safety on api/, backend/, config/, patcher/, platform/.
            return name.contains("/client/") || name.contains("/fabric/") || name.contains("/gui/");
        }
        return name.contains("/client/")
                || name.contains("/gui/")
                || name.endsWith("$ClientSetup")
                || name.contains("$ClientSetup$");
    }

    private void verifyDistSafety(String target, ClassNode cn) {
        if (isClientOnlyModClass(target, cn.name)) {
            return;
        }
        checkedServerSafeClasses++;
        checkNotClientRef(cn.name + " (superclass)", cn.superName);
        if (cn.interfaces != null) {
            for (String itf : cn.interfaces) checkNotClientRef(cn.name + " (interface)", itf);
        }
        for (FieldNode f : cn.fields) {
            checkDescNotClientRef(cn.name + "." + f.name, f.desc);
        }
        for (MethodNode m : cn.methods) {
            String ctx = cn.name + "#" + m.name + m.desc;
            checkDescNotClientRef(ctx, m.desc);
            if (m.instructions == null) continue;
            for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min) {
                    checkNotClientRef(ctx, min.owner);
                    checkDescNotClientRef(ctx, min.desc);
                } else if (insn instanceof FieldInsnNode fin) {
                    checkNotClientRef(ctx, fin.owner);
                    checkDescNotClientRef(ctx, fin.desc);
                } else if (insn instanceof TypeInsnNode tin) {
                    checkNotClientRef(ctx, tin.desc);
                }
            }
        }
    }

    private void checkNotClientRef(String ctx, String internalName) {
        if (internalName == null) return;
        for (String prefix : CLIENT_ONLY_REFS) {
            if (internalName.startsWith(prefix)) {
                errors.add("DIST-LEAK in server-safe class " + ctx + " -> " + internalName);
                return;
            }
        }
    }

    private void checkDescNotClientRef(String ctx, String desc) {
        if (desc == null) return;
        for (String prefix : CLIENT_ONLY_REFS) {
            if (desc.contains("L" + prefix)) {
                errors.add("DIST-LEAK in server-safe descriptor " + ctx + " -> " + desc);
                return;
            }
        }
    }

    private static SrgMappings loadTinyV2SrgMappings(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).startsWith("tiny\t2\t")) {
            throw new IOException("Unsupported Tiny v2 mapping file: " + path);
        }
        String[] header = lines.get(0).split("\t");
        int srgCol = -1;
        int namedCol = -1;
        for (int i = 3; i < header.length; i++) {
            if ("srg".equals(header[i])) srgCol = i - 3;
            if ("named".equals(header[i])) namedCol = i - 3;
        }
        if (srgCol < 0 || namedCol < 0) {
            throw new IOException("Tiny v2 header missing srg/named columns: " + lines.get(0));
        }

        Map<String, String> officialToNamed = new HashMap<>(16384);
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("c\t")) {
                String[] p = line.split("\t");
                if (p.length > 1 + Math.max(srgCol, namedCol)) {
                    String named = !p[1 + namedCol].isEmpty() ? p[1 + namedCol] : (!p[1 + srgCol].isEmpty() ? p[1 + srgCol] : p[1]);
                    officialToNamed.put(p[1], named);
                }
            }
        }

        SrgMappings out = new SrgMappings();
        String curClass = null;
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("c\t")) {
                String[] p = line.split("\t");
                if (p.length > 1 + Math.max(srgCol, namedCol)) {
                    curClass = !p[1 + namedCol].isEmpty() ? p[1 + namedCol] : (!p[1 + srgCol].isEmpty() ? p[1 + srgCol] : p[1]);
                } else {
                    curClass = null;
                }
            } else if (curClass != null && line.startsWith("\tm\t")) {
                String[] p = line.split("\t");
                if (p.length > 3 + Math.max(srgCol, namedCol)) {
                    String desc = remapDesc(p[2], officialToNamed);
                    String srgName = p[3 + srgCol];
                    String namedName = p[3 + namedCol];
                    if (!namedName.isEmpty() && !srgName.isEmpty()) {
                        out.namedMethodToSrg.computeIfAbsent(curClass, k -> new HashMap<>()).put(namedName + desc, srgName);
                    }
                }
            } else if (curClass != null && line.startsWith("\tf\t")) {
                String[] p = line.split("\t");
                if (p.length > 3 + Math.max(srgCol, namedCol)) {
                    String desc = remapDesc(p[2], officialToNamed);
                    String srgName = p[3 + srgCol];
                    String namedName = p[3 + namedCol];
                    if (!namedName.isEmpty() && !srgName.isEmpty()) {
                        out.namedFieldToSrg.computeIfAbsent(curClass, k -> new HashMap<>()).put(namedName + ":" + desc, srgName);
                    }
                }
            }
        }
        return out;
    }

    private static String remapDesc(String desc, Map<String, String> classMap) {
        StringBuilder sb = new StringBuilder(desc.length());
        int i = 0;
        while (i < desc.length()) {
            char c = desc.charAt(i);
            if (c == 'L') {
                int semi = desc.indexOf(';', i);
                if (semi < 0) {
                    sb.append(desc.substring(i));
                    break;
                }
                String cls = desc.substring(i + 1, semi);
                sb.append('L').append(classMap.getOrDefault(cls, cls)).append(';');
                i = semi + 1;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private void remapNamedMcClassesToSrg(SrgMappings srg) {
        for (ClassInfo info : index.values()) {
            if (!info.fromNamedMcJar) continue;
            Map<String, String> mMap = srg.namedMethodToSrg.get(info.name);
            if (mMap != null && !mMap.isEmpty()) {
                Set<String> remapped = new HashSet<>(info.methods.size());
                for (String m : info.methods) {
                    String srgName = mMap.get(m);
                    if (srgName != null) {
                        int paren = m.indexOf('(');
                        remapped.add(srgName + m.substring(paren));
                    } else {
                        remapped.add(m);
                    }
                }
                info.methods.clear();
                info.methods.addAll(remapped);
            }
            Map<String, String> fMap = srg.namedFieldToSrg.get(info.name);
            if (fMap != null && !fMap.isEmpty()) {
                Set<String> remapped = new HashSet<>(info.fields.size());
                for (String f : info.fields) {
                    String srgName = fMap.get(f);
                    if (srgName != null) {
                        int colon = f.indexOf(':');
                        remapped.add(srgName + f.substring(colon));
                    } else {
                        remapped.add(f);
                    }
                }
                info.fields.clear();
                info.fields.addAll(remapped);
            }
        }
    }
}
