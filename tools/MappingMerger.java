// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
import net.fabricmc.mappingio.adapter.ForwardingMappingVisitor;
import net.fabricmc.mappingio.adapter.MappingSourceNsSwitch;
import net.fabricmc.mappingio.format.proguard.ProGuardFileReader;
import net.fabricmc.mappingio.format.tiny.Tiny2FileReader;
import net.fabricmc.mappingio.format.tiny.Tiny2FileWriter;
import net.fabricmc.mappingio.tree.MemoryMappingTree;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Merges Mojang official ProGuard client mappings (named -> official) with Fabric Intermediary
 * Tiny v2 mappings (official -> intermediary) into a unified Tiny v2 file with namespaces
 * {@code official}, {@code named}, and {@code intermediary}.
 *
 * <p>Important: never copies obfuscated {@code official} names into empty {@code intermediary}
 * slots on subclass overrides (such as {@code Screen#render} inheriting {@code Renderable#method_25394}),
 * so {@code tiny-remapper} resolves inherited interface/superclass Intermediary names accurately.
 */
public final class MappingMerger {

    private MappingMerger() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            System.err.println("Usage: MappingMerger <client.txt> <intermediary.tiny> <out-merged.tiny>");
            System.exit(2);
        }
        Path proguardPath = Path.of(args[0]);
        Path intermediaryPath = Path.of(args[1]);
        Path outPath = Path.of(args[2]);

        MemoryMappingTree tree = new MemoryMappingTree();

        // 1. Read Mojang ProGuard mappings (named -> official) and flip source namespace to "official"
        try (BufferedReader pgReader = Files.newBufferedReader(proguardPath, StandardCharsets.UTF_8)) {
            ProGuardFileReader.read(pgReader, "named", "official", new MappingSourceNsSwitch(tree, "official"));
        }

        // 2. Merge Fabric Intermediary Tiny v2 mappings (official -> intermediary) on shared "official" namespace
        try (BufferedReader intReader = Files.newBufferedReader(intermediaryPath, StandardCharsets.UTF_8)) {
            Tiny2FileReader.read(intReader, new MappingSourceNsSwitch(tree, "official"));
        }

        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        try (BufferedWriter writer = Files.newBufferedWriter(outPath, StandardCharsets.UTF_8);
             Tiny2FileWriter tinyWriter = new Tiny2FileWriter(writer, false)) {
            tree.accept(new ForwardingMappingVisitor(tinyWriter) {
                // Keep empty dst names empty so tiny-remapper inherits parent/interface mappings cleanly
            });
        }

        System.out.println("[MappingMerger] Wrote clean merged Tiny v2 (" + tree.getClasses().size()
                + " classes, namespaces=" + tree.getSrcNamespace() + " -> " + tree.getDstNamespaces()
                + ") to " + outPath);
    }
}
