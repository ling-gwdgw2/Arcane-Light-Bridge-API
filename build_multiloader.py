#!/usr/bin/env python3
"""
Arcane Light Bridge — Zero-Gradle Multi-Loader Build & Verification Pipeline
Targets:
  - API-Only        (Java 17, major <= 61, pure Java zero-dependency public API + sources JAR)
  - NeoForge 1.21.1 (Java 21, major <= 65, Iris compatible)
  - Forge 1.20.1    (Java 17, major <= 61, SRG remapped via tiny-remapper, Oculus compatible)

Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
"""
import argparse
import glob
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import unittest
import zipfile

MOD_ID = 'arcanelight_bridge'
MOD_VERSION = '1.1.0'
BASE_DIR = os.path.dirname(os.path.abspath(__file__))

# Sibling Zoltraak repo used as optional shared dependency/remapper cache when local libs/ are absent
SIBLING_ZOLTRAAK_DIR = os.environ.get(
    'ZOLTRAAK_REPO_DIR',
    os.path.normpath(os.path.join(BASE_DIR, '..', 'Zoltraak Cinematic - NeoForge 1.21.1')),
)

NEOFORGE_ONLY_FILES = {
    'ArcaneLightBridgeMod.java',
    'ArcaneLightClientEvents.java',
    'NeoForgePlatformHelper.java',
}

NEOFORGE_ONLY_BYTECODE_MARKERS = (
    b'net/neoforged/',
    b'ModConfigSpec',
    b'fromNamespaceAndPath',
)

GLSL_INCLUDES = (
    'alb_binding_gl.glsl',
    'alb_binding_vk.glsl',
    'alb_eval_pbr.glsl',
    'alb_volumetric.glsl',
)

PATCH_RECIPES = ('bliss', 'complementary', 'bsl', 'photon', 'solas', 'makeup')

TARGET_SPECS = {
    'api': {
        'label': 'Public API-Only (Java 17)',
        'jar_name': f'{MOD_ID}-api-{MOD_VERSION}.jar',
        'sources_jar_name': f'{MOD_ID}-api-{MOD_VERSION}-sources.jar',
        'max_major': 61,
    },
    'neoforge': {
        'label': 'NeoForge 1.21.1',
        'jar_name': f'{MOD_ID}-neoforge-1.21.1-{MOD_VERSION}.jar',
        'max_major': 65,
        'manifest_path': 'META-INF/neoforge.mods.toml',
        'spi_impl': 'com.frierenflight.arcanelight.platform.neoforge.NeoForgePlatformHelper',
    },
    'forge': {
        'label': 'Forge 1.20.1',
        'jar_name': f'{MOD_ID}-forge-1.20.1-{MOD_VERSION}.jar',
        'max_major': 61,
        'manifest_path': 'META-INF/mods.toml',
        'spi_impl': 'com.frierenflight.arcanelight.forge.platform.ForgePlatformHelper',
    },
}


def find_jdk_tool(name):
    java_home = os.environ.get('JAVA_HOME')
    if java_home:
        candidate = os.path.join(java_home, 'bin', name + ('.exe' if os.name == 'nt' else ''))
        if os.path.isfile(candidate):
            return candidate
    found = shutil.which(name)
    if found:
        return found
    raise FileNotFoundError(f"JDK tool '{name}' not found on PATH or JAVA_HOME")


javac_path = find_jdk_tool('javac')
jar_path = find_jdk_tool('jar')
java_path = find_jdk_tool('java')


def resolve_dep_dir(rel_path):
    local = os.path.join(BASE_DIR, rel_path)
    if os.path.isdir(local):
        return local
    sibling = os.path.join(SIBLING_ZOLTRAAK_DIR, rel_path)
    if os.path.isdir(sibling):
        return sibling
    return local


def find_optional_zoltraak_jar(loader_key):
    pattern = f'zoltraak_cinematic-{loader_key}-*.jar'
    for search_root in (BASE_DIR, SIBLING_ZOLTRAAK_DIR):
        matches = sorted(glob.glob(os.path.join(search_root, pattern)))
        if matches:
            return matches[-1]
    return None


def collect_java_files(root_dir):
    files = []
    for root, _, fnames in os.walk(root_dir):
        for fname in sorted(fnames):
            if fname.endswith('.java'):
                files.append(os.path.join(root, fname))
    return files


def _replace_rl_from_namespace_and_path(code):
    """Replaces ResourceLocation.fromNamespaceAndPath(a, b) with new ResourceLocation(a, b)
    using balanced-parenthesis, string-, and comment-aware scanning."""
    marker = 'ResourceLocation.fromNamespaceAndPath('
    out = []
    i = 0
    n = len(code)
    while i < n:
        c = code[i]
        # Preserve comments and string/char literals untouched
        if c == '/' and i + 1 < n and code[i + 1] == '/':
            nl = code.find('\n', i + 2)
            end = n if nl < 0 else nl + 1
            out.append(code[i:end])
            i = end
            continue
        if c == '/' and i + 1 < n and code[i + 1] == '*':
            end = code.find('*/', i + 2)
            end = n if end < 0 else end + 2
            out.append(code[i:end])
            i = end
            continue
        if c in ('"', "'"):
            q = c
            j = i + 1
            while j < n:
                if code[j] == '\\':
                    j += 2
                    continue
                if code[j] == q:
                    j += 1
                    break
                j += 1
            out.append(code[i:j])
            i = j
            continue

        if code.startswith(marker, i) and (i == 0 or not (code[i - 1].isalnum() or code[i - 1] in ('_', '$'))):
            arg_start = i + len(marker)
            j = arg_start
            depth = 1
            comma_idx = -1
            while j < n and depth > 0:
                ch = code[j]
                if ch == '/' and j + 1 < n and code[j + 1] == '/':
                    nl = code.find('\n', j + 2)
                    j = n if nl < 0 else nl + 1
                    continue
                if ch == '/' and j + 1 < n and code[j + 1] == '*':
                    end = code.find('*/', j + 2)
                    j = n if end < 0 else end + 2
                    continue
                if ch in ('"', "'"):
                    q = ch
                    j += 1
                    while j < n:
                        if code[j] == '\\':
                            j += 2
                            continue
                        if code[j] == q:
                            j += 1
                            break
                        j += 1
                    continue
                if ch in ('(', '[', '{'):
                    depth += 1
                elif ch in (')', ']', '}'):
                    depth -= 1
                    if depth == 0:
                        break
                elif ch == ',' and depth == 1 and comma_idx < 0:
                    comma_idx = j
                j += 1

            if depth == 0 and comma_idx >= 0:
                arg1 = _replace_rl_from_namespace_and_path(code[arg_start:comma_idx].strip())
                arg2 = _replace_rl_from_namespace_and_path(code[comma_idx + 1:j].strip())
                out.append(f'new ResourceLocation({arg1}, {arg2})')
                i = j + 1
                continue

        out.append(c)
        i += 1
    return ''.join(out)


def adapt_common_source_for_forge(code, filename=''):
    """Adapts NeoForge 1.21.1 shared trunk Java source into Forge 1.20.1 Java 17 source."""
    code = code.replace('net.neoforged.neoforge.common.ModConfigSpec', 'net.minecraftforge.common.ForgeConfigSpec')
    code = code.replace('ModConfigSpec', 'ForgeConfigSpec')
    code = _replace_rl_from_namespace_and_path(code)
    return code


def stamp_manifest_version(src_path, dst_path):
    os.makedirs(os.path.dirname(dst_path), exist_ok=True)
    with open(src_path, 'r', encoding='utf-8') as rf:
        content = rf.read().replace('${mod_version}', MOD_VERSION)
    with open(dst_path, 'w', encoding='utf-8') as wf:
        wf.write(content)


def copy_legal_files(out_classes_dir):
    for legal_name in ('LICENSE', 'NOTICE.txt'):
        src = os.path.join(BASE_DIR, legal_name)
        if os.path.isfile(src):
            shutil.copy2(src, os.path.join(out_classes_dir, legal_name))
            meta_dir = os.path.join(out_classes_dir, 'META-INF')
            os.makedirs(meta_dir, exist_ok=True)
            shutil.copy2(src, os.path.join(meta_dir, legal_name))


def write_manifest_file(manifest_path, title=MOD_ID):
    os.makedirs(os.path.dirname(manifest_path), exist_ok=True)
    with open(manifest_path, 'w', encoding='utf-8', newline='\n') as mf:
        mf.write('Manifest-Version: 1.0\n')
        mf.write(f'Implementation-Title: {title}\n')
        mf.write(f'Implementation-Version: {MOD_VERSION}\n')
        mf.write('Implementation-Vendor: Aling7788565\n')
        mf.write(f'Specification-Title: {title}\n')
        mf.write(f'Specification-Version: {MOD_VERSION}\n')


def clean_build():
    build_dir = os.path.join(BASE_DIR, 'build')
    if os.path.exists(build_dir):
        shutil.rmtree(build_dir)
        print(f'[Clean] Removed build staging directory: {build_dir}')


def build_api():
    print('\n==================================================')
    print('  BUILDING: ARCANE LIGHT BRIDGE (API-ONLY JAVA 17)')
    print('==================================================')
    api_src_dir = os.path.join(BASE_DIR, 'src', 'main', 'java', 'com', 'frierenflight', 'arcanelight', 'api')
    java_files = collect_java_files(api_src_dir)
    if not java_files:
        print(f'[API FAIL] No Java files found in {api_src_dir}')
        return False

    out_dir = os.path.join(BASE_DIR, 'build', 'api', 'classes')
    src_stage = os.path.join(BASE_DIR, 'build', 'api', 'sources')
    for d in (out_dir, src_stage):
        if os.path.exists(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)

    print(f'[API] Compiling {len(java_files)} pure-Java API files with Java 17 (zero classpath deps)...')
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', '17', '-proc:none',
         '-d', out_dir] + java_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print('[API FAIL] Compilation failed!')
        print(res.stderr)
        return False
    print('[API SUCCESS] Pure-Java compilation completed!')

    copy_legal_files(out_dir)
    pom_src = os.path.join(BASE_DIR, 'pom.xml')
    if os.path.isfile(pom_src):
        maven_meta = os.path.join(out_dir, 'META-INF', 'maven', 'com.frierenflight', 'arcanelight-api')
        os.makedirs(maven_meta, exist_ok=True)
        shutil.copy2(pom_src, os.path.join(maven_meta, 'pom.xml'))
        with open(os.path.join(maven_meta, 'pom.properties'), 'w', encoding='utf-8', newline='\n') as pf:
            pf.write(f'groupId=com.frierenflight\nartifactId=arcanelight-api\nversion={MOD_VERSION}\n')

    manifest_file = os.path.join(BASE_DIR, 'build', 'api', 'MANIFEST.MF')
    write_manifest_file(manifest_file, title='arcanelight-api')
    api_jar = os.path.join(BASE_DIR, TARGET_SPECS['api']['jar_name'])
    if os.path.exists(api_jar):
        os.remove(api_jar)
    res_jar = subprocess.run(
        [jar_path, '--create', '--file', api_jar, '--manifest', manifest_file, '-C', out_dir, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        print('[API FAIL] API JAR packaging failed!')
        print(res_jar.stderr)
        return False

    # Also build -sources.jar for IDE autocomplete and Javadoc inspection
    dst_pkg = os.path.join(src_stage, 'com', 'frierenflight', 'arcanelight', 'api')
    for jf in java_files:
        rel = os.path.relpath(jf, api_src_dir)
        dst_jf = os.path.join(dst_pkg, rel)
        os.makedirs(os.path.dirname(dst_jf), exist_ok=True)
        shutil.copy2(jf, dst_jf)
    copy_legal_files(src_stage)
    sources_jar = os.path.join(BASE_DIR, TARGET_SPECS['api']['sources_jar_name'])
    if os.path.exists(sources_jar):
        os.remove(sources_jar)
    res_src = subprocess.run(
        [jar_path, '--create', '--file', sources_jar, '--manifest', manifest_file, '-C', src_stage, '.'],
        capture_output=True, text=True,
    )
    if res_src.returncode != 0:
        print('[API FAIL] API sources JAR packaging failed!')
        print(res_src.stderr)
        return False

    print(f'[API SUCCESS] Created: {api_jar} ({os.path.getsize(api_jar)} bytes)')
    print(f'[API SUCCESS] Created: {sources_jar} ({os.path.getsize(sources_jar)} bytes)')
    return True


def build_neoforge():
    print('\n==================================================')
    print('  BUILDING: ARCANE LIGHT BRIDGE (NEOFORGE 1.21.1)')
    print('==================================================')
    libs_dir = resolve_dep_dir('libs')
    if not os.path.isdir(libs_dir):
        print(f'[NeoForge FAIL] Missing libs/ directory: {libs_dir}')
        return False

    out_dir = os.path.join(BASE_DIR, 'build', 'neoforge', 'classes')
    if os.path.exists(out_dir):
        shutil.rmtree(out_dir)
    os.makedirs(out_dir, exist_ok=True)

    cp_entries = [os.path.join(libs_dir, '*')]
    zol_jar = find_optional_zoltraak_jar('neoforge')
    if zol_jar:
        cp_entries.append(zol_jar)
        print(f'[NeoForge] Soft-depend compile API: {os.path.basename(zol_jar)}')
    else:
        print('[NeoForge FAIL] Optional compile-time Zoltraak NeoForge JAR not found (needed for ZoltraakLightAdapter)')
        return False

    java_files = collect_java_files(os.path.join(BASE_DIR, 'src', 'main', 'java'))
    print(f'[NeoForge] Compiling {len(java_files)} Java files with Java 21...')
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '-source', '21', '-target', '21', '-proc:none',
         '-cp', os.pathsep.join(cp_entries), '-d', out_dir] + java_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print('[NeoForge FAIL] Compilation failed!')
        print(res.stderr)
        return False
    print('[NeoForge SUCCESS] Compilation completed!')

    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    stamp_manifest_version(
        os.path.join(res_src, 'META-INF', 'neoforge.mods.toml'),
        os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml'),
    )
    copy_legal_files(out_dir)

    manifest_file = os.path.join(BASE_DIR, 'build', 'neoforge', 'MANIFEST.MF')
    write_manifest_file(manifest_file)
    jar_out = os.path.join(BASE_DIR, TARGET_SPECS['neoforge']['jar_name'])
    if os.path.exists(jar_out):
        os.remove(jar_out)
    res_jar = subprocess.run(
        [jar_path, '--create', '--file', jar_out, '--manifest', manifest_file, '-C', out_dir, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        print('[NeoForge FAIL] JAR packaging failed!')
        print(res_jar.stderr)
        return False
    print(f'[NeoForge SUCCESS] Created: {jar_out} ({os.path.getsize(jar_out)} bytes)')
    return True


def build_forge():
    print('\n==================================================')
    print('  BUILDING: ARCANE LIGHT BRIDGE (FORGE 1.20.1)')
    print('==================================================')
    libs_forge = resolve_dep_dir('libs_forge')
    remapper_dir = resolve_dep_dir(os.path.join('tools', 'remapper'))
    if not os.path.isdir(libs_forge) or not os.path.isdir(remapper_dir):
        print(f'[Forge FAIL] Missing libs_forge ({libs_forge}) or tools/remapper ({remapper_dir})')
        return False

    stage_src = os.path.join(BASE_DIR, 'build', 'forge', 'src')
    out_dir = os.path.join(BASE_DIR, 'build', 'forge', 'classes')
    for d in (stage_src, out_dir):
        if os.path.exists(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)

    # 1. Stage shared trunk files (adapted for Forge 1.20.1 Java 17)
    trunk_root = os.path.join(BASE_DIR, 'src', 'main', 'java')
    trunk_count = 0
    for root, _, files in os.walk(trunk_root):
        for fname in sorted(files):
            if not fname.endswith('.java') or fname in NEOFORGE_ONLY_FILES:
                continue
            src_f = os.path.join(root, fname)
            rel = os.path.relpath(src_f, trunk_root)
            dst_f = os.path.join(stage_src, rel)
            os.makedirs(os.path.dirname(dst_f), exist_ok=True)
            with open(src_f, 'r', encoding='utf-8') as rf:
                code = rf.read()
            adapted = adapt_common_source_for_forge(code, fname)
            with open(dst_f, 'w', encoding='utf-8') as wf:
                wf.write(adapted)
            trunk_count += 1

    # 2. Overlay Forge 1.20.1 files
    forge_src_root = os.path.join(BASE_DIR, 'forge', 'src', 'main', 'java')
    forge_count = 0
    for root, _, files in os.walk(forge_src_root):
        for fname in sorted(files):
            if not fname.endswith('.java'):
                continue
            src_f = os.path.join(root, fname)
            rel = os.path.relpath(src_f, forge_src_root)
            dst_f = os.path.join(stage_src, rel)
            os.makedirs(os.path.dirname(dst_f), exist_ok=True)
            shutil.copy2(src_f, dst_f)
            forge_count += 1

    cp_entries = [os.path.join(libs_forge, '*')]
    zol_forge_jar = find_optional_zoltraak_jar('forge')
    if zol_forge_jar:
        cp_entries.append(zol_forge_jar)
        print(f'[Forge] Soft-depend compile API: {os.path.basename(zol_forge_jar)}')
    else:
        print('[Forge FAIL] Optional compile-time Zoltraak Forge JAR not found')
        return False

    staged_files = collect_java_files(stage_src)
    print(f'[Forge] Compiling {len(staged_files)} staged files ({trunk_count} trunk + {forge_count} forge) with Java 17...')
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', '17', '-proc:none',
         '-cp', os.pathsep.join(cp_entries), '-d', out_dir] + staged_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print('[Forge FAIL] Compilation failed!')
        print(res.stderr)
        return False
    print('[Forge SUCCESS] Compilation completed!')

    # 3. Copy shared resources + Forge overrides
    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    nf_toml = os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml')
    if os.path.exists(nf_toml):
        os.remove(nf_toml)

    forge_res = os.path.join(BASE_DIR, 'forge', 'src', 'main', 'resources')
    shutil.copytree(forge_res, out_dir, dirs_exist_ok=True)
    stamp_manifest_version(
        os.path.join(forge_res, 'META-INF', 'mods.toml'),
        os.path.join(out_dir, 'META-INF', 'mods.toml'),
    )
    copy_legal_files(out_dir)

    manifest_file = os.path.join(BASE_DIR, 'build', 'forge', 'MANIFEST.MF')
    write_manifest_file(manifest_file)
    moj_jar = os.path.join(BASE_DIR, 'build', 'forge', 'unmapped.jar')
    final_jar = os.path.join(BASE_DIR, TARGET_SPECS['forge']['jar_name'])
    for p in (moj_jar, final_jar):
        if os.path.exists(p):
            os.remove(p)

    res_jar = subprocess.run(
        [jar_path, '--create', '--file', moj_jar, '--manifest', manifest_file, '-C', out_dir, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        print('[Forge FAIL] Unmapped JAR creation failed!')
        print(res_jar.stderr)
        return False

    # 4. Remap Mojang -> SRG via tiny-remapper
    tiny_jars = glob.glob(os.path.join(remapper_dir, '*.jar'))
    srg_tiny = os.path.join(remapper_dir, 'mappings-srg.tiny')
    mc_merged = os.path.join(libs_forge, 'forge-1.20.1-minecraft-merged.jar')
    forge_univ = os.path.join(libs_forge, 'forge-universal.jar')
    remap_cmd = [
        java_path, '-cp', os.pathsep.join(tiny_jars),
        'net.fabricmc.tinyremapper.Main',
        moj_jar, final_jar, srg_tiny, 'named', 'srg',
        '--ignoreconflicts', '--fixpackageaccess',
        mc_merged, forge_univ,
    ]
    print('[Forge] Remapping bytecode to SRG (Searge) mappings for Forge 1.20.1...')
    res_rm = subprocess.run(remap_cmd, capture_output=True, text=True)
    if res_rm.returncode != 0 or not os.path.isfile(final_jar):
        print('[Forge FAIL] SRG remapping failed!')
        print(res_rm.stdout)
        print(res_rm.stderr)
        return False
    print(f'[Forge SUCCESS] Remapped and Created: {final_jar} ({os.path.getsize(final_jar)} bytes)')
    return True


class VerificationReport:
    def __init__(self):
        self.all_passed = True

    def check(self, cond, pass_msg, fail_msg):
        if cond:
            print(f'  [PASS] {pass_msg}')
        else:
            print(f'  [FAIL] {fail_msg}')
            self.all_passed = False


def _has_parenthesized_ternary_in_expr(stripped):
    """Balanced-parenthesis detector catching parenthesized ternaries adjacent to operators
    (even when branches contain nested function calls like max(x, 0.0))."""
    ops = set('+-*/<>!=')
    n = len(stripped)
    for i, ch in enumerate(stripped):
        if ch != '(':
            continue
        # Find previous non-whitespace token to distinguish function calls from grouped expressions
        prev_idx = i - 1
        while prev_idx >= 0 and stripped[prev_idx].isspace():
            prev_idx -= 1
        prev_ch = stripped[prev_idx] if prev_idx >= 0 else ''
        is_func_call = False
        if prev_ch and (prev_ch.isalnum() or prev_ch == '_'):
            tok_start = prev_idx
            while tok_start > 0 and (stripped[tok_start - 1].isalnum() or stripped[tok_start - 1] == '_'):
                tok_start -= 1
            prev_word = stripped[tok_start:prev_idx + 1]
            if prev_word not in ('return', 'case'):
                is_func_call = True
        if is_func_call:
            continue

        # Scan balanced (...) and look for top-level '?' followed by ':' (with no ';' inside)
        depth = 1
        j = i + 1
        saw_q = False
        saw_colon_after_q = False
        saw_semi = False
        while j < n and depth > 0:
            cj = stripped[j]
            if cj == '(':
                depth += 1
            elif cj == ')':
                depth -= 1
                if depth == 0:
                    break
            elif depth == 1:
                if cj == ';':
                    saw_semi = True
                    break
                elif cj == '?':
                    saw_q = True
                elif cj == ':' and saw_q:
                    saw_colon_after_q = True
            j += 1

        if depth != 0 or saw_semi or not saw_colon_after_q:
            continue

        next_idx = j + 1
        while next_idx < n and stripped[next_idx].isspace():
            next_idx += 1
        next_ch = stripped[next_idx] if next_idx < n else ''

        if prev_ch in ops or next_ch in ops:
            return True
    return False


def check_glsl_veil_and_spirv_safety(source, name):
    """Static GLSL verification: Veil AST ternary safety, SPIR-V texture2D guard, include guards."""
    issues = []
    stripped = re.sub(r'/\*.*?\*/', '', source, flags=re.S)
    stripped = re.sub(r'//[^\n]*', '', stripped)

    if '#ifndef ' not in source or '#endif' not in source:
        issues.append(f'{name}: missing #ifndef/#endif include guard')
    # Allow texture2D ONLY inside guarded GLSL 120 fallback of alb_binding_gl.glsl
    if re.search(r'\btexture2D\s*\(', stripped):
        if name != 'alb_binding_gl.glsl' or '#if __VERSION__ >= 130' not in source:
            issues.append(f'{name}: uses deprecated texture2D() outside GLSL 120 version guard (breaks GLSL 330/SPIR-V)')
    if _has_parenthesized_ternary_in_expr(stripped):
        issues.append(f'{name}: nested parenthesized ternary inside expression (Veil AST hazard)')
    return issues


def verify_api_jar():
    spec = TARGET_SPECS['api']
    jar_file = os.path.join(BASE_DIR, spec['jar_name'])
    sources_jar = os.path.join(BASE_DIR, spec['sources_jar_name'])
    print('\n==================================================')
    print(f"  TESTING: {spec['label']} ({spec['jar_name']})")
    print('==================================================')
    rep = VerificationReport()
    if not os.path.isfile(jar_file):
        rep.check(False, '', f'API JAR not found: {jar_file}')
        return False

    with zipfile.ZipFile(jar_file, 'r') as z:
        names = set(z.namelist())
        print(f'Total entries: {len(names)}')

        bad_majors = []
        non_api_classes = []
        api_leaks = []
        forbidden_refs = (
            b'net/minecraft/', b'com/mojang/', b'org/lwjgl/',
            b'net/neoforged/', b'net/minecraftforge/', b'net/fabricmc/',
        )
        cls_count = 0
        for n in names:
            if not n.endswith('.class'):
                continue
            cls_count += 1
            if not n.startswith('com/frierenflight/arcanelight/api/'):
                non_api_classes.append(n)
            raw = z.read(n)
            if len(raw) >= 8:
                major = struct.unpack('>H', raw[6:8])[0]
                if major > spec['max_major']:
                    bad_majors.append(f'{n}:major={major}')
            for marker in forbidden_refs:
                if marker in raw:
                    api_leaks.append(f"{os.path.basename(n)}->{marker.decode('ascii')}")

        rep.check(
            cls_count >= 10 and not bad_majors and not non_api_classes,
            f'API bytecode compliance: {cls_count} classes all <= Java 17 (major 61) strictly under com.frierenflight.arcanelight.api',
            f'API bytecode issues: count={cls_count}, majors={bad_majors}, non_api={non_api_classes}',
        )
        rep.check(
            not api_leaks,
            'API zero-dependency purity: 0 MC/GL/VK/NeoForge/Forge/Fabric references',
            f'API leaks: {api_leaks}',
        )
        lic_ok = 'LICENSE' in names and 'META-INF/LICENSE' in names and 'Apache License' in z.read('LICENSE').decode('utf-8', errors='replace')
        notice_ok = 'NOTICE.txt' in names and 'META-INF/NOTICE.txt' in names and 'Aling7788565' in z.read('NOTICE.txt').decode('utf-8', errors='replace')
        pom_ok = 'META-INF/maven/com.frierenflight/arcanelight-api/pom.xml' in names
        mf_text = z.read('META-INF/MANIFEST.MF').decode('utf-8', errors='replace') if 'META-INF/MANIFEST.MF' in names else ''
        mf_ok = 'Implementation-Title: arcanelight-api' in mf_text and 'Specification-Title: arcanelight-api' in mf_text
        rep.check(lic_ok and notice_ok and pom_ok and mf_ok, 'API legal, manifest & Maven metadata: Apache-2.0 LICENSE, attribution NOTICE.txt, arcanelight-api MANIFEST, and pom.xml bundled', 'Missing or mismatched API legal/manifest/Maven metadata')
        rep.check('logo.png' not in names, 'API JAR cleanliness: logo.png not leaked into API JAR', 'Unexpected logo.png leaked into API JAR')

    src_ok = False
    if os.path.isfile(sources_jar):
        with zipfile.ZipFile(sources_jar, 'r') as sz:
            snames = set(sz.namelist())
            src_ok = (
                any(n.endswith('ArcaneLightApi.java') for n in snames)
                and 'META-INF/LICENSE' in snames
                and 'logo.png' not in snames
            )
    rep.check(src_ok, f"API sources JAR verified ({spec['sources_jar_name']})", f'Missing or invalid API sources JAR: {sources_jar}')
    return rep.all_passed


def verify_jar(target_key):
    if target_key == 'api':
        return verify_api_jar()
    spec = TARGET_SPECS[target_key]
    jar_file = os.path.join(BASE_DIR, spec['jar_name'])
    print('\n==================================================')
    print(f"  TESTING: {spec['label']} ({spec['jar_name']})")
    print('==================================================')
    rep = VerificationReport()
    if not os.path.isfile(jar_file):
        rep.check(False, '', f'JAR not found: {jar_file}')
        return False

    with zipfile.ZipFile(jar_file, 'r') as z:
        names = set(z.namelist())
        print(f'Total entries: {len(names)}')

        # 1. Bytecode version & no test classes
        bad_majors = []
        test_leaks = []
        for n in names:
            if not n.endswith('.class'):
                continue
            if '/test/' in n:
                test_leaks.append(n)
            raw = z.read(n)
            if len(raw) >= 8:
                major = struct.unpack('>H', raw[6:8])[0]
                if major > spec['max_major']:
                    bad_majors.append(f'{n}:major={major}')
        rep.check(
            not bad_majors and not test_leaks,
            f"Bytecode compliance: All classes <= major {spec['max_major']}, 0 test classes bundled",
            f'Bytecode errors: majors={bad_majors}, tests={test_leaks}',
        )

        # 2. Manifest, Logo, LICENSE, NOTICE, SPI
        mp = spec['manifest_path']
        m_ok = False
        if mp in names:
            mc = z.read(mp).decode('utf-8', errors='replace')
            m_ok = (
                '${mod_version}' not in mc
                and f'modId="{MOD_ID}"' in mc
                and f'version="{MOD_VERSION}"' in mc
                and 'license="Apache-2.0"' in mc
                and 'logoFile="logo.png"' in mc
            )
        rep.check(m_ok, f'Mod manifest ({mp}): modId={MOD_ID}, version={MOD_VERSION}, Apache-2.0, logoFile="logo.png"', f'Invalid manifest {mp}')
        logo_ok = 'logo.png' in names and z.read('logo.png').startswith(b'\x89PNG\r\n\x1a\n')
        rep.check(logo_ok, 'Bundled mod icon: logo.png (valid PNG) verified at JAR root', 'Missing or invalid logo.png at JAR root')
        lic_ok = 'LICENSE' in names and 'META-INF/LICENSE' in names and 'Apache License' in z.read('LICENSE').decode('utf-8', errors='replace')
        rep.check(lic_ok, 'Bundled Apache-2.0 LICENSE at root and META-INF/', 'Missing or non-Apache-2.0 LICENSE')
        rep.check('NOTICE.txt' in names and 'META-INF/NOTICE.txt' in names, 'Bundled NOTICE.txt at root and META-INF/', 'Missing NOTICE.txt')

        spi_file = 'META-INF/services/com.frierenflight.arcanelight.platform.IPlatformHelper'
        spi_ok = spi_file in names and z.read(spi_file).decode('utf-8').strip() == spec['spi_impl']
        spi_cls = spec['spi_impl'].replace('.', '/') + '.class'
        rep.check(spi_ok and spi_cls in names, f"ServiceLoader SPI: {spec['spi_impl']} verified", f'SPI mismatch in {spi_file}')

        # 3. Localization parity
        en_p = f'assets/{MOD_ID}/lang/en_us.json'
        th_p = f'assets/{MOD_ID}/lang/th_th.json'
        en = json.loads(z.read(en_p).decode('utf-8'))
        th = json.loads(z.read(th_p).decode('utf-8'))
        fmt_re = re.compile(r'%(?:\d+\$)?[sd%]')
        fmt_mismatch = [k for k in en if k in th and fmt_re.findall(en[k]) != fmt_re.findall(th[k])]
        blanks = [k for k, v in list(en.items()) + list(th.items()) if not isinstance(v, str) or not v.strip()]
        rep.check(
            set(en.keys()) == set(th.keys()) and not blanks and not fmt_mismatch,
            f'Localization parity: en_us.json & th_th.json matched ({len(en)} keys, zero blanks, format specifiers verified)',
            f'Localization mismatch: diff={set(en)^set(th)}, blanks={blanks}, fmt={fmt_mismatch}',
        )

        # 4. GLSL includes (OpenGL + Vulkan parity & Veil/SPIR-V safety)
        glsl_issues = []
        gl_bind = ''
        vk_bind = ''
        for inc in GLSL_INCLUDES:
            inc_path = f'assets/{MOD_ID}/glsl/{inc}'
            if inc_path not in names:
                glsl_issues.append(f'missing:{inc}')
                continue
            src = z.read(inc_path).decode('utf-8')
            glsl_issues.extend(check_glsl_veil_and_spirv_safety(src, inc))
            if inc == 'alb_binding_gl.glsl':
                gl_bind = src
            elif inc == 'alb_binding_vk.glsl':
                vk_bind = src
        for fn in (
            'albFetchVec4', 'albFetchVoxelSlabByte', 'albFetchMacroSlabByte', 'albTestByteBit', 'albTestMaskBit24',
            'albHasFeatureFlag', 'albFetchTileMask', 'albFetchExtTileMask',
            'albFetchXzGridMask0', 'albFetchXzGridMask1',
            'albFetchVoxelToroidal', 'albFetchVoxel',
            'albSampleDepth', 'albLinearizeDepth', 'albProjectViewToScreen', 'albIsDepthOccluded',
        ):
            if fn not in gl_bind or fn not in vk_bind:
                glsl_issues.append(f'GL/VK binding contract missing {fn}')
        rep.check(
            not glsl_issues,
            f'GLSL includes: All {len(GLSL_INCLUDES)} files verified (OpenGL/Vulkan contract parity, Veil/SPIR-V safe)',
            f'GLSL issues: {glsl_issues}',
        )

        # 5. Patch recipes validation
        recipe_issues = []
        for fam in PATCH_RECIPES:
            rp = f'assets/{MOD_ID}/patches/{fam}.json'
            if rp not in names:
                recipe_issues.append(f'missing:{rp}')
                continue
            data = json.loads(z.read(rp).decode('utf-8'))
            for inc in data.get('includesToCopy', []):
                if f'assets/{MOD_ID}/glsl/{inc}' not in names:
                    recipe_issues.append(f'{fam}: missing include {inc}')
            for rule in data.get('rules', []):
                for anch in rule.get('anchors', []):
                    if anch.get('type', 'REGEX').upper() in ('REGEX', 'BRACE_BLOCK_START', 'BRACE_BLOCK_END'):
                        try:
                            re.compile(anch['pattern'])
                        except re.error as e:
                            recipe_issues.append(f"{fam}/{rule.get('id')}: bad regex {e}")
                snippet_wrapped = '#ifndef S\n#define S\n' + rule.get('snippet', '') + '\n#endif\n'
                for glsl_err in check_glsl_veil_and_spirv_safety(snippet_wrapped, f"{fam}:{rule.get('id')}"):
                    recipe_issues.append(glsl_err)
        rep.check(
            not recipe_issues,
            f"Patch recipes: All {len(PATCH_RECIPES)} shader recipes verified ({', '.join(PATCH_RECIPES)})",
            f'Patch recipe issues: {recipe_issues}',
        )

        # 6. Dedicated-Server Dist-Safety on Public API (zero client/MC/GL/VK references in api/*)
        api_leaks = []
        forbidden_api_refs = (b'net/minecraft/', b'com/mojang/', b'org/lwjgl/', b'net/neoforged/', b'net/minecraftforge/')
        for n in names:
            if n.startswith('com/frierenflight/arcanelight/api/') and n.endswith('.class'):
                raw = z.read(n)
                for marker in forbidden_api_refs:
                    if marker in raw:
                        api_leaks.append(f"{os.path.basename(n)}->{marker.decode('ascii')}")
        rep.check(
            not api_leaks,
            'Public API purity & Dist-Safety: com.frierenflight.arcanelight.api.* has 0 MC/GL/VK/loader references',
            f'API purity leaks: {api_leaks}',
        )

        # 7. Forge-specific isolation & SRG checks
        if target_key == 'forge':
            nf_leaks = []
            for n in names:
                if not n.endswith('.class'):
                    continue
                raw = z.read(n)
                for m in NEOFORGE_ONLY_BYTECODE_MARKERS:
                    if m in raw:
                        nf_leaks.append(f"{n}:{m.decode('ascii')}")
            rep.check(
                not nf_leaks,
                'Forge bytecode isolation: Zero NeoForge-only markers leaked into Forge JAR',
                f'Forge NeoForge leaks: {nf_leaks[:8]}',
            )

            srg_targets = (
                'com/frierenflight/arcanelight/client/backend/gl/AlbFloatDataTexture.class',
                'com/frierenflight/arcanelight/client/gui/PatcherScreen.class',
                'com/frierenflight/arcanelight/forge/client/ForgeClientEvents.class',
            )
            missing_srg = [t for t in srg_targets if t not in names or b'm_' not in z.read(t)]
            rep.check(
                not missing_srg,
                f'Forge SRG remapping: Verified m_ runtime bytecode in {len(srg_targets)} core client classes',
                f'Forge SRG missing m_ methods in: {missing_srg}',
            )

    # 8. Optional ASM Bytecode Link & Dedicated-Server Dist-Safety Verifier from sibling Zoltraak repo
    verifier_src = os.path.join(SIBLING_ZOLTRAAK_DIR, 'tools', 'verify', 'BytecodeLinkVerifier.java')
    remapper_dir = resolve_dep_dir(os.path.join('tools', 'remapper'))
    if os.path.isfile(verifier_src) and os.path.isdir(remapper_dir):
        v_bin = os.path.join(BASE_DIR, 'build', 'verify_classes')
        os.makedirs(v_bin, exist_ok=True)
        asm_cp = os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
        if not os.path.isfile(os.path.join(v_bin, 'BytecodeLinkVerifier.class')):
            subprocess.run(
                [javac_path, '-cp', asm_cp, '-d', v_bin, verifier_src],
                check=True, capture_output=True, text=True,
            )
        dep_dir = resolve_dep_dir('libs' if target_key == 'neoforge' else 'libs_forge')
        stage_deps = os.path.join(BASE_DIR, 'build', f'verify_deps_{target_key}')
        if os.path.exists(stage_deps):
            shutil.rmtree(stage_deps)
        os.makedirs(stage_deps, exist_ok=True)
        dep_jars = list(glob.glob(os.path.join(dep_dir, '*.jar')))
        zol_jar = find_optional_zoltraak_jar(target_key)
        if zol_jar:
            dep_jars.append(zol_jar)
        for dj in dep_jars:
            dst = os.path.join(stage_deps, os.path.basename(dj))
            try:
                os.link(dj, dst)
            except OSError:
                shutil.copy2(dj, dst)

        cmd = [
            java_path, '-cp', f'{v_bin}{os.pathsep}{asm_cp}',
            'BytecodeLinkVerifier',
            '--target', target_key,
            '--mod-jar', jar_file,
            '--libs-dir', stage_deps,
        ]
        if target_key == 'forge':
            cmd.extend(['--srg-mappings', os.path.join(remapper_dir, 'mappings-srg.tiny')])
        res_v = subprocess.run(cmd, capture_output=True, text=True)
        ok_v = res_v.returncode == 0
        summary_line = (res_v.stdout or '').strip().splitlines()[-1] if (res_v.stdout or '').strip() else ''
        rep.check(
            ok_v,
            f'ASM Bytecode Link & Dist-Safety Check: {summary_line}',
            f'ASM Bytecode check failed:\n{res_v.stdout}\n{res_v.stderr}',
        )

    return rep.all_passed


def run_python_unit_tests():
    py_dir = os.path.join(BASE_DIR, 'tests', 'python')
    if not os.path.isdir(py_dir):
        return True
    print('\n==================================================')
    print('  UNIT TESTS: Arcane Light Bridge (tests/python/)')
    print('==================================================')
    suite = unittest.defaultTestLoader.discover(py_dir, pattern='test_*.py')
    result = unittest.TextTestRunner(verbosity=1).run(suite)
    return result.wasSuccessful()


def run_java_unit_tests():
    test_src = os.path.join(BASE_DIR, 'src', 'test', 'java')
    if not os.path.isdir(test_src):
        return True
    print('\n==================================================')
    print('  UNIT TESTS: Pure-Java & Zoltraak Integration (src/test/java/)')
    print('==================================================')

    nf_classes = os.path.join(BASE_DIR, 'build', 'neoforge', 'classes')
    nf_jar = os.path.join(BASE_DIR, TARGET_SPECS['neoforge']['jar_name'])
    prod_cp = nf_classes if os.path.isdir(nf_classes) else nf_jar
    if not os.path.exists(prod_cp):
        if not build_neoforge():
            return False
        prod_cp = nf_classes

    libs_dir = resolve_dep_dir('libs')
    zol_jar = find_optional_zoltraak_jar('neoforge')
    cp_entries = [prod_cp, os.path.join(libs_dir, '*')]
    if zol_jar:
        cp_entries.append(zol_jar)
    libs_forge = resolve_dep_dir('libs_forge')
    for extra in ('night-config-core.jar', 'night-config-toml.jar'):
        cand = os.path.join(libs_forge, extra)
        if os.path.exists(cand):
            cp_entries.append(cand)
    compile_cp = os.pathsep.join(cp_entries)

    test_files = []
    test_classes = []
    for root, _, files in os.walk(test_src):
        for fname in sorted(files):
            if not fname.endswith('.java'):
                continue
            fpath = os.path.join(root, fname)
            test_files.append(fpath)
            if fname.endswith('Test.java') and fname != 'UnitTest.java':
                rel = os.path.relpath(fpath, test_src).replace(os.sep, '/')
                test_classes.append(rel[:-5].replace('/', '.'))

    test_bin = os.path.join(BASE_DIR, 'build', 'test', 'classes')
    if os.path.exists(test_bin):
        shutil.rmtree(test_bin)
    os.makedirs(test_bin, exist_ok=True)

    res_cmp = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '-source', '21', '-target', '21', '-proc:none',
         '-cp', compile_cp, '-d', test_bin] + test_files,
        capture_output=True, text=True,
    )
    if res_cmp.returncode != 0:
        print('  [FAIL] Java unit test compilation failed!')
        print(res_cmp.stderr)
        return False

    run_cp = f'{test_bin}{os.pathsep}{compile_cp}'
    res_run = subprocess.run(
        [java_path, '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8',
         '-cp', run_cp, 'com.frierenflight.arcanelight.test.AlbUnitTestRunner'] + sorted(test_classes),
        capture_output=True, text=True, encoding='utf-8', errors='replace',
    )
    if res_run.stdout:
        print(res_run.stdout.rstrip())
    if res_run.stderr:
        print(res_run.stderr.rstrip())
    return res_run.returncode == 0


def main():
    parser = argparse.ArgumentParser(description='Arcane Light Bridge Multi-Loader Builder & Verifier')
    parser.add_argument('--clean', action='store_true')
    parser.add_argument('--target', choices=('api', 'neoforge', 'forge', 'all'), default=None)
    parser.add_argument('--verify', action='store_true')
    parser.add_argument('--test', action='store_true')
    parser.add_argument('--unit-test', action='store_true')
    args = parser.parse_args()

    if args.unit_test:
        ok = run_python_unit_tests() and run_java_unit_tests()
        sys.exit(0 if ok else 1)

    if args.clean:
        clean_build()

    ok = True
    targets = []
    if args.target == 'all':
        targets = ['api', 'neoforge', 'forge']
    elif args.target:
        targets = [args.target]

    for t in targets:
        if t == 'api':
            built = build_api()
        elif t == 'neoforge':
            built = build_neoforge()
        else:
            built = build_forge()
        if not built:
            sys.exit(1)

    if args.verify or args.test:
        check_targets = targets if targets else ['api', 'neoforge', 'forge']
        for t in check_targets:
            if not verify_jar(t):
                ok = False
        if not run_python_unit_tests():
            ok = False
        if not run_java_unit_tests():
            ok = False

        print('\n==================================================')
        if ok:
            print('  ALL COMPREHENSIVE TESTS PASSED (100% HEALTHY)!')
        else:
            print('  VERIFICATION FAILED — SEE ERRORS ABOVE!')
        print('==================================================')
        sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
