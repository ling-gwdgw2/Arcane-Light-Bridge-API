#!/usr/bin/env python3
"""
Arcane Light Bridge — Zero-Gradle Multi-Loader & Multi-Version Build & Verification Pipeline
Targets (v1.2.0):
  - api             (Java 17, major <= 61, pure-Java zero-dependency public API + sources JAR)
  - neoforge        (NeoForge 1.21.1, Java 21, Mojmap, Iris compatible)
  - forge           (Forge 1.20.1, Java 17, SRG remapped via tiny-remapper, Oculus compatible)
  - fabric-1.21.1   (Fabric 1.21.1, Java 21, Intermediary remapped, Iris + optional ModMenu)
  - fabric-1.20.1   (Fabric 1.20.1, Java 17, Intermediary remapped, Iris + optional ModMenu)
  - neoforge-1.21.4 (NeoForge 1.21.4, Java 21, Mojmap, Iris compatible)
  - fabric-1.21.4   (Fabric 1.21.4, Java 21, Intermediary remapped, Iris + optional ModMenu)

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
MOD_VERSION = '1.2.0'
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DEPS_CACHE = os.path.join(BASE_DIR, 'deps_cache')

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

ALL_TARGETS = (
    'api',
    'neoforge',
    'forge',
    'fabric-1.21.1',
    'fabric-1.20.1',
    'neoforge-1.21.4',
    'fabric-1.21.4',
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
        'loader': 'api',
        'mc_version': None,
        'jar_name': f'{MOD_ID}-api-{MOD_VERSION}.jar',
        'sources_jar_name': f'{MOD_ID}-api-{MOD_VERSION}-sources.jar',
        'java_release': 17,
        'max_major': 61,
    },
    'neoforge': {
        'label': 'NeoForge 1.21.1',
        'loader': 'neoforge',
        'mc_version': '1.21.1',
        'jar_name': f'{MOD_ID}-neoforge-1.21.1-{MOD_VERSION}.jar',
        'java_release': 21,
        'max_major': 65,
        'manifest_path': 'META-INF/neoforge.mods.toml',
        'spi_impl': 'com.frierenflight.arcanelight.platform.neoforge.NeoForgePlatformHelper',
    },
    'forge': {
        'label': 'Forge 1.20.1',
        'loader': 'forge',
        'mc_version': '1.20.1',
        'jar_name': f'{MOD_ID}-forge-1.20.1-{MOD_VERSION}.jar',
        'java_release': 17,
        'max_major': 61,
        'manifest_path': 'META-INF/mods.toml',
        'spi_impl': 'com.frierenflight.arcanelight.forge.platform.ForgePlatformHelper',
    },
    'fabric-1.21.1': {
        'label': 'Fabric 1.21.1',
        'loader': 'fabric',
        'mc_version': '1.21.1',
        'jar_name': f'{MOD_ID}-fabric-1.21.1-{MOD_VERSION}.jar',
        'java_release': 21,
        'max_major': 65,
        'manifest_path': 'fabric.mod.json',
        'spi_impl': 'com.frierenflight.arcanelight.fabric.platform.FabricPlatformHelper',
        'mc_range': '>=1.21 <=1.21.1',
        'fabricloader_range': '>=0.16.0',
        'fabric_events_dir': os.path.join('fabric', '1.21', 'src', 'main', 'java'),
    },
    'fabric-1.20.1': {
        'label': 'Fabric 1.20.1',
        'loader': 'fabric',
        'mc_version': '1.20.1',
        'jar_name': f'{MOD_ID}-fabric-1.20.1-{MOD_VERSION}.jar',
        'java_release': 17,
        'max_major': 61,
        'manifest_path': 'fabric.mod.json',
        'spi_impl': 'com.frierenflight.arcanelight.fabric.platform.FabricPlatformHelper',
        'mc_range': '1.20.1',
        'fabricloader_range': '>=0.15.11',
        'fabric_events_dir': os.path.join('fabric', '1.20.1', 'src', 'main', 'java'),
    },
    'neoforge-1.21.4': {
        'label': 'NeoForge 1.21.4',
        'loader': 'neoforge',
        'mc_version': '1.21.4',
        'jar_name': f'{MOD_ID}-neoforge-1.21.4-{MOD_VERSION}.jar',
        'java_release': 21,
        'max_major': 65,
        'manifest_path': 'META-INF/neoforge.mods.toml',
        'spi_impl': 'com.frierenflight.arcanelight.platform.neoforge.NeoForgePlatformHelper',
    },
    'fabric-1.21.4': {
        'label': 'Fabric 1.21.4',
        'loader': 'fabric',
        'mc_version': '1.21.4',
        'jar_name': f'{MOD_ID}-fabric-1.21.4-{MOD_VERSION}.jar',
        'java_release': 21,
        'max_major': 65,
        'manifest_path': 'fabric.mod.json',
        'spi_impl': 'com.frierenflight.arcanelight.fabric.platform.FabricPlatformHelper',
        'mc_range': '1.21.4',
        'fabricloader_range': '>=0.16.0',
        'fabric_events_dir': os.path.join('fabric', '1.21', 'src', 'main', 'java'),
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
    for root in (BASE_DIR, SIBLING_ZOLTRAAK_DIR):
        cand = os.path.join(root, rel_path)
        if os.path.isdir(cand):
            return cand
    if rel_path == os.path.join('tools', 'remapper'):
        cached = os.path.join(DEPS_CACHE, 'remapper')
        if os.path.isdir(cached):
            return cached
    return os.path.join(BASE_DIR, rel_path)


def ensure_zoltraak_compile_jar(loader_key):
    """Returns real sibling Zoltraak JAR when available, otherwise compiles pure-Java API stubs."""
    if loader_key in ('neoforge', 'forge'):
        pattern = f'zoltraak_cinematic-{loader_key}-*.jar'
        for search_root in (BASE_DIR, SIBLING_ZOLTRAAK_DIR):
            matches = sorted(glob.glob(os.path.join(search_root, pattern)))
            if matches:
                return matches[-1]
    stub_jar = os.path.join(BASE_DIR, 'build', 'stubs', 'zoltraak-api-stub.jar')
    if os.path.isfile(stub_jar):
        return stub_jar
    stub_src = os.path.join(BASE_DIR, 'tools', 'stubs', 'zoltraak')
    stub_classes = os.path.join(BASE_DIR, 'build', 'stubs', 'zoltraak_classes')
    if os.path.exists(stub_classes):
        shutil.rmtree(stub_classes)
    os.makedirs(stub_classes, exist_ok=True)
    stub_files = collect_java_files(stub_src)
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', '17', '-proc:none', '-d', stub_classes] + stub_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        raise RuntimeError(f'Failed compiling Zoltraak API stubs:\n{res.stderr}')
    res_jar = subprocess.run(
        [jar_path, '--create', '--file', stub_jar, '-C', stub_classes, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        raise RuntimeError(f'Failed packaging Zoltraak API stub JAR:\n{res_jar.stderr}')
    return stub_jar


def collect_java_files(root_dir):
    files = []
    for root, _, fnames in os.walk(root_dir):
        for fname in sorted(fnames):
            if fname.endswith('.java'):
                files.append(os.path.join(root, fname))
    return files


def copy_java_tree(src_root, dst_root, exclude_names=()):
    count = 0
    for root, _, files in os.walk(src_root):
        for fname in sorted(files):
            if not fname.endswith('.java') or fname in exclude_names:
                continue
            src_f = os.path.join(root, fname)
            rel = os.path.relpath(src_f, src_root)
            dst_f = os.path.join(dst_root, rel)
            os.makedirs(os.path.dirname(dst_f), exist_ok=True)
            shutil.copy2(src_f, dst_f)
            count += 1
    return count


def stamp_template_file(src_path, dst_path, replacements):
    os.makedirs(os.path.dirname(dst_path), exist_ok=True)
    with open(src_path, 'r', encoding='utf-8') as rf:
        content = rf.read()
    for k, v in replacements.items():
        content = content.replace(k, str(v))
    with open(dst_path, 'w', encoding='utf-8', newline='\n') as wf:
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


def run_tiny_remapper(remapper_dir, src_jar, dst_jar, mappings_tiny, from_ns, to_ns, classpath_jars):
    tiny_jars = glob.glob(os.path.join(remapper_dir, '*.jar'))
    cmd = [
        java_path, '-cp', os.pathsep.join(tiny_jars),
        'net.fabricmc.tinyremapper.Main',
        src_jar, dst_jar, mappings_tiny, from_ns, to_ns,
        '--ignoreconflicts', '--fixpackageaccess',
    ] + list(classpath_jars)
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0 or not os.path.isfile(dst_jar):
        print(res.stdout)
        print(res.stderr)
        return False
    return True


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
        [javac_path, '-encoding', 'UTF-8', '--release', '17', '-proc:none', '-d', out_dir] + java_files,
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


def build_neoforge_1211():
    print('\n==================================================')
    print('  BUILDING: ARCANE LIGHT BRIDGE (NEOFORGE 1.21.1)')
    print('==================================================')
    libs_dir = resolve_dep_dir('libs')
    if not os.path.isdir(libs_dir):
        print(f'[NeoForge 1.21.1 FAIL] Missing libs/ directory: {libs_dir}')
        return False

    out_dir = os.path.join(BASE_DIR, 'build', 'neoforge', 'classes')
    if os.path.exists(out_dir):
        shutil.rmtree(out_dir)
    os.makedirs(out_dir, exist_ok=True)

    zol_jar = ensure_zoltraak_compile_jar('neoforge')
    print(f'[NeoForge 1.21.1] Soft-depend compile API: {os.path.basename(zol_jar)}')
    cp_entries = [os.path.join(libs_dir, '*'), zol_jar]

    java_files = collect_java_files(os.path.join(BASE_DIR, 'src', 'main', 'java'))
    print(f'[NeoForge 1.21.1] Compiling {len(java_files)} Java files with Java 21...')
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', '21', '-proc:none',
         '-cp', os.pathsep.join(cp_entries), '-d', out_dir] + java_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print('[NeoForge 1.21.1 FAIL] Compilation failed!')
        print(res.stderr)
        return False
    print('[NeoForge 1.21.1 SUCCESS] Compilation completed!')

    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    stamp_template_file(
        os.path.join(res_src, 'META-INF', 'neoforge.mods.toml'),
        os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml'),
        {'${mod_version}': MOD_VERSION},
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
        print('[NeoForge 1.21.1 FAIL] JAR packaging failed!')
        print(res_jar.stderr)
        return False
    print(f'[NeoForge 1.21.1 SUCCESS] Created: {jar_out} ({os.path.getsize(jar_out)} bytes)')
    return True


def build_neoforge_1214():
    print('\n==================================================')
    print('  BUILDING: ARCANE LIGHT BRIDGE (NEOFORGE 1.21.4)')
    print('==================================================')
    mc_dir = os.path.join(DEPS_CACHE, 'mc', '1.21.4')
    nf_dir = os.path.join(DEPS_CACHE, 'neoforge-1.21.4')
    mc_named = os.path.join(mc_dir, 'client-1.21.4-named.jar')
    if not os.path.isfile(mc_named) or not os.path.isdir(nf_dir):
        print('[NeoForge 1.21.4 FAIL] Missing deps_cache for 1.21.4. Run: python tools/fetch_deps.py')
        return False

    stage_src = os.path.join(BASE_DIR, 'build', 'neoforge-1.21.4', 'src')
    out_dir = os.path.join(BASE_DIR, 'build', 'neoforge-1.21.4', 'classes')
    for d in (stage_src, out_dir):
        if os.path.exists(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)

    trunk_cnt = copy_java_tree(os.path.join(BASE_DIR, 'src', 'main', 'java'), stage_src)
    ver_cnt = copy_java_tree(os.path.join(BASE_DIR, 'versions', '1.21.4', 'src', 'main', 'java'), stage_src)
    nf_cnt = copy_java_tree(os.path.join(BASE_DIR, 'neoforge-1.21.4', 'src', 'main', 'java'), stage_src)

    zol_jar = ensure_zoltraak_compile_jar('neoforge-1.21.4')
    cp_entries = [
        mc_named,
        os.path.join(mc_dir, 'libs', '*'),
        os.path.join(nf_dir, '*'),
        zol_jar,
    ]
    staged_files = collect_java_files(stage_src)
    print(f'[NeoForge 1.21.4] Compiling {len(staged_files)} staged files ({trunk_cnt} trunk, {ver_cnt} 1.21.4 compat, {nf_cnt} NF 21.4) with Java 21...')
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', '21', '-proc:none',
         '-cp', os.pathsep.join(cp_entries), '-d', out_dir] + staged_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print('[NeoForge 1.21.4 FAIL] Compilation failed!')
        print(res.stderr)
        return False
    print('[NeoForge 1.21.4 SUCCESS] Compilation completed!')

    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    nf_res = os.path.join(BASE_DIR, 'neoforge-1.21.4', 'src', 'main', 'resources')
    shutil.copytree(nf_res, out_dir, dirs_exist_ok=True)
    stamp_template_file(
        os.path.join(nf_res, 'META-INF', 'neoforge.mods.toml'),
        os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml'),
        {'${mod_version}': MOD_VERSION},
    )
    copy_legal_files(out_dir)

    manifest_file = os.path.join(BASE_DIR, 'build', 'neoforge-1.21.4', 'MANIFEST.MF')
    write_manifest_file(manifest_file)
    jar_out = os.path.join(BASE_DIR, TARGET_SPECS['neoforge-1.21.4']['jar_name'])
    if os.path.exists(jar_out):
        os.remove(jar_out)
    res_jar = subprocess.run(
        [jar_path, '--create', '--file', jar_out, '--manifest', manifest_file, '-C', out_dir, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        print('[NeoForge 1.21.4 FAIL] JAR packaging failed!')
        print(res_jar.stderr)
        return False
    print(f'[NeoForge 1.21.4 SUCCESS] Created: {jar_out} ({os.path.getsize(jar_out)} bytes)')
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

    trunk_count = copy_java_tree(os.path.join(BASE_DIR, 'src', 'main', 'java'), stage_src, exclude_names=NEOFORGE_ONLY_FILES)
    ver_count = copy_java_tree(os.path.join(BASE_DIR, 'versions', '1.20.1', 'src', 'main', 'java'), stage_src)
    forge_count = copy_java_tree(os.path.join(BASE_DIR, 'forge', 'src', 'main', 'java'), stage_src)

    zol_forge_jar = ensure_zoltraak_compile_jar('forge')
    print(f'[Forge] Soft-depend compile API: {os.path.basename(zol_forge_jar)}')
    cp_entries = [os.path.join(libs_forge, '*'), zol_forge_jar]

    staged_files = collect_java_files(stage_src)
    print(f'[Forge] Compiling {len(staged_files)} staged files ({trunk_count} trunk + {ver_count} 1.20.1 compat + {forge_count} forge) with Java 17...')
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

    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    nf_toml = os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml')
    if os.path.exists(nf_toml):
        os.remove(nf_toml)

    forge_res = os.path.join(BASE_DIR, 'forge', 'src', 'main', 'resources')
    shutil.copytree(forge_res, out_dir, dirs_exist_ok=True)
    stamp_template_file(
        os.path.join(forge_res, 'META-INF', 'mods.toml'),
        os.path.join(out_dir, 'META-INF', 'mods.toml'),
        {'${mod_version}': MOD_VERSION},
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

    srg_tiny = os.path.join(remapper_dir, 'mappings-srg.tiny')
    mc_merged = os.path.join(libs_forge, 'forge-1.20.1-minecraft-merged.jar')
    forge_univ = os.path.join(libs_forge, 'forge-universal.jar')
    print('[Forge] Remapping bytecode to SRG (Searge) mappings for Forge 1.20.1...')
    if not run_tiny_remapper(remapper_dir, moj_jar, final_jar, srg_tiny, 'named', 'srg', [mc_merged, forge_univ]):
        print('[Forge FAIL] SRG remapping failed!')
        return False
    print(f'[Forge SUCCESS] Remapped and Created: {final_jar} ({os.path.getsize(final_jar)} bytes)')
    return True


def build_fabric(target_key):
    spec = TARGET_SPECS[target_key]
    mc_ver = spec['mc_version']
    java_rel = spec['java_release']
    print('\n==================================================')
    print(f"  BUILDING: ARCANE LIGHT BRIDGE ({spec['label'].upper()})")
    print('==================================================')

    mc_dir = os.path.join(DEPS_CACHE, 'mc', mc_ver)
    fab_dir = os.path.join(DEPS_CACHE, 'fabric', mc_ver)
    remapper_dir = resolve_dep_dir(os.path.join('tools', 'remapper'))
    mc_named = os.path.join(mc_dir, f'client-{mc_ver}-named.jar')
    merged_tiny = os.path.join(mc_dir, f'mappings-merged-{mc_ver}.tiny')
    fab_named_dir = os.path.join(fab_dir, 'named')
    loader_jars = glob.glob(os.path.join(fab_dir, 'fabric-loader-*.jar'))

    if not os.path.isfile(mc_named) or not os.path.isfile(merged_tiny) or not os.path.isdir(fab_named_dir) or not loader_jars:
        print(f"[{spec['label']} FAIL] Missing deps_cache for {mc_ver}. Run: python tools/fetch_deps.py")
        return False

    stage_src = os.path.join(BASE_DIR, 'build', target_key, 'src')
    out_dir = os.path.join(BASE_DIR, 'build', target_key, 'classes')
    for d in (stage_src, out_dir):
        if os.path.exists(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)

    trunk_cnt = copy_java_tree(os.path.join(BASE_DIR, 'src', 'main', 'java'), stage_src, exclude_names=NEOFORGE_ONLY_FILES)
    ver_overlay = os.path.join(BASE_DIR, 'versions', mc_ver, 'src', 'main', 'java')
    ver_cnt = copy_java_tree(ver_overlay, stage_src) if os.path.isdir(ver_overlay) else 0
    fab_shared_cnt = copy_java_tree(os.path.join(BASE_DIR, 'fabric', 'src', 'main', 'java'), stage_src)
    fab_ver_cnt = copy_java_tree(os.path.join(BASE_DIR, spec['fabric_events_dir']), stage_src)

    zol_jar = ensure_zoltraak_compile_jar(target_key)
    mc_lib_jars = sorted(glob.glob(os.path.join(mc_dir, 'libs', '*.jar')))
    fab_named_jars = sorted(glob.glob(os.path.join(fab_named_dir, '*.jar')))
    cp_jars = [mc_named] + loader_jars + fab_named_jars + mc_lib_jars + [zol_jar]

    staged_files = collect_java_files(stage_src)
    print(f"[{spec['label']}] Compiling {len(staged_files)} staged files ({trunk_cnt} trunk, {ver_cnt} compat, {fab_shared_cnt + fab_ver_cnt} fabric) with Java {java_rel}...")
    res = subprocess.run(
        [javac_path, '-encoding', 'UTF-8', '--release', str(java_rel), '-proc:none',
         '-cp', os.pathsep.join(cp_jars), '-d', out_dir] + staged_files,
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        print(f"[{spec['label']} FAIL] Compilation failed!")
        print(res.stderr)
        return False
    print(f"[{spec['label']} SUCCESS] Compilation completed!")

    res_src = os.path.join(BASE_DIR, 'src', 'main', 'resources')
    shutil.copytree(res_src, out_dir, dirs_exist_ok=True)
    nf_toml = os.path.join(out_dir, 'META-INF', 'neoforge.mods.toml')
    if os.path.exists(nf_toml):
        os.remove(nf_toml)

    fab_res = os.path.join(BASE_DIR, 'fabric', 'src', 'main', 'resources')
    shutil.copytree(fab_res, out_dir, dirs_exist_ok=True)
    stamp_template_file(
        os.path.join(fab_res, 'fabric.mod.json'),
        os.path.join(out_dir, 'fabric.mod.json'),
        {
            '${mod_version}': MOD_VERSION,
            '${mc_range}': spec['mc_range'],
            '${java_major}': java_rel,
            '${fabricloader_range}': spec['fabricloader_range'],
        },
    )
    copy_legal_files(out_dir)

    manifest_file = os.path.join(BASE_DIR, 'build', target_key, 'MANIFEST.MF')
    write_manifest_file(manifest_file)
    moj_jar = os.path.join(BASE_DIR, 'build', target_key, 'unmapped.jar')
    final_jar = os.path.join(BASE_DIR, spec['jar_name'])
    for p in (moj_jar, final_jar):
        if os.path.exists(p):
            os.remove(p)

    res_jar = subprocess.run(
        [jar_path, '--create', '--file', moj_jar, '--manifest', manifest_file, '-C', out_dir, '.'],
        capture_output=True, text=True,
    )
    if res_jar.returncode != 0:
        print(f"[{spec['label']} FAIL] Unmapped JAR creation failed!")
        print(res_jar.stderr)
        return False

    print(f"[{spec['label']}] Remapping bytecode to Intermediary mappings for MC {mc_ver}...")
    if not run_tiny_remapper(remapper_dir, moj_jar, final_jar, merged_tiny, 'named', 'intermediary', cp_jars):
        print(f"[{spec['label']} FAIL] Intermediary remapping failed!")
        return False
    print(f"[{spec['label']} SUCCESS] Remapped and Created: {final_jar} ({os.path.getsize(final_jar)} bytes)")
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
    if re.search(r'\btexture2D\s*\(', stripped):
        if name != 'alb_binding_gl.glsl' or '#if __VERSION__ >= 130' not in source:
            issues.append(f'{name}: uses deprecated texture2D() outside GLSL 120 version guard (breaks GLSL 330/SPIR-V)')
    if _has_parenthesized_ternary_in_expr(stripped):
        issues.append(f'{name}: nested parenthesized ternary inside expression (Veil AST hazard)')
    return issues


def ensure_asm_verifier_compiled(remapper_dir):
    v_src = os.path.join(BASE_DIR, 'tools', 'verify', 'AlbBytecodeVerifier.java')
    v_bin = os.path.join(BASE_DIR, 'build', 'verify_classes')
    os.makedirs(v_bin, exist_ok=True)
    v_cls = os.path.join(v_bin, 'AlbBytecodeVerifier.class')
    if not os.path.isfile(v_cls) or os.path.getmtime(v_cls) < os.path.getmtime(v_src):
        asm_cp = os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
        res = subprocess.run(
            [javac_path, '-encoding', 'UTF-8', '--release', '17', '-cp', asm_cp, '-d', v_bin, v_src],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            raise RuntimeError(f'Failed compiling AlbBytecodeVerifier.java:\n{res.stderr}')
    return v_bin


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
            b'net/neoforged/', b'net/minecraftforge/', b'net/fabricmc/', b'com/terraformersmc/',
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
            'API zero-dependency purity: 0 MC/GL/VK/NeoForge/Forge/Fabric/ModMenu references',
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
    loader = spec['loader']
    mc_ver = spec['mc_version']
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
            mc_text = z.read(mp).decode('utf-8', errors='replace')
            if loader == 'fabric':
                fm = json.loads(mc_text)
                m_ok = (
                    '${' not in mc_text
                    and fm.get('id') == MOD_ID
                    and fm.get('version') == MOD_VERSION
                    and fm.get('license') == 'Apache-2.0'
                    and fm.get('icon') == 'logo.png'
                    and fm.get('environment') == 'client'
                    and 'client' in fm.get('entrypoints', {})
                    and 'modmenu' in fm.get('entrypoints', {})
                )
            else:
                m_ok = (
                    '${mod_version}' not in mc_text
                    and f'modId="{MOD_ID}"' in mc_text
                    and f'version="{MOD_VERSION}"' in mc_text
                    and 'license="Apache-2.0"' in mc_text
                    and 'logoFile="logo.png"' in mc_text
                )
        rep.check(m_ok, f'Mod manifest ({mp}): modId={MOD_ID}, version={MOD_VERSION}, Apache-2.0, logo.png', f'Invalid manifest {mp}')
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

        # 6. Public API + Decoupled Config purity
        api_leaks = []
        forbidden_api_refs = (
            b'net/minecraft/', b'com/mojang/', b'org/lwjgl/',
            b'net/neoforged/', b'net/minecraftforge/', b'net/fabricmc/', b'com/terraformersmc/',
        )
        config_spec_leaks = []
        for n in names:
            if not n.endswith('.class'):
                continue
            raw = z.read(n)
            if b'ModConfigSpec' in raw or b'ForgeConfigSpec' in raw or b'com/electronwill/nightconfig/' in raw:
                config_spec_leaks.append(n)
            if n.startswith('com/frierenflight/arcanelight/api/'):
                for marker in forbidden_api_refs:
                    if marker in raw:
                        api_leaks.append(f"{os.path.basename(n)}->{marker.decode('ascii')}")
        rep.check(
            not api_leaks,
            'Public API purity & Dist-Safety: com.frierenflight.arcanelight.api.* has 0 MC/GL/VK/loader references',
            f'API purity leaks: {api_leaks}',
        )
        rep.check(
            not config_spec_leaks,
            'Decoupled Config purity: 0 ModConfigSpec / ForgeConfigSpec / NightConfig references across all classes',
            f'Legacy config leaks: {config_spec_leaks}',
        )

        # 7. Loader & MC-Version Isolation Checks
        forbidden_by_target = []
        if loader == 'forge':
            forbidden_by_target.extend([b'net/neoforged/', b'net/fabricmc/', b'com/terraformersmc/'])
        elif loader == 'neoforge':
            forbidden_by_target.extend([b'net/minecraftforge/', b'net/fabricmc/', b'com/terraformersmc/'])
        elif loader == 'fabric':
            forbidden_by_target.extend([b'net/neoforged/', b'net/minecraftforge/'])

        if mc_ver == '1.20.1':
            forbidden_by_target.append(b'fromNamespaceAndPath')
        if mc_ver == '1.21.4':
            forbidden_by_target.extend([b'getMinBuildHeight', b'getMaxBuildHeight', b'RegisterClientReloadListenersEvent'])

        isolation_leaks = []
        for n in names:
            if not n.endswith('.class'):
                continue
            raw = z.read(n)
            for marker in forbidden_by_target:
                if marker in raw:
                    isolation_leaks.append(f"{os.path.basename(n)}:{marker.decode('ascii')}")
        rep.check(
            not isolation_leaks,
            f'Loader & MC {mc_ver} isolation: 0 cross-loader or wrong-MC-version bytecode leaks',
            f'Isolation leaks: {isolation_leaks[:8]}',
        )

        # 8. Target-specific remapping checks (SRG for Forge, Intermediary for Fabric)
        if loader == 'forge':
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
        elif loader == 'fabric':
            interm_targets = (
                'com/frierenflight/arcanelight/client/backend/gl/AlbFloatDataTexture.class',
                'com/frierenflight/arcanelight/client/gui/PatcherScreen.class',
                'com/frierenflight/arcanelight/fabric/client/FabricClientEvents.class',
            )
            missing_interm = [
                t for t in interm_targets
                if t not in names or (b'net/minecraft/class_' not in z.read(t) or b'method_' not in z.read(t))
            ]
            rep.check(
                not missing_interm,
                f'Fabric Intermediary remapping: Verified net/minecraft/class_ & method_ bytecode in {len(interm_targets)} core client classes',
                f'Fabric Intermediary missing remapped symbols in: {missing_interm}',
            )

    # 9. Offline ASM Bytecode Link & Dedicated-Server Dist-Safety Check
    remapper_dir = resolve_dep_dir(os.path.join('tools', 'remapper'))
    if os.path.isdir(remapper_dir):
        v_bin = ensure_asm_verifier_compiled(remapper_dir)
        asm_cp = os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
        cmd = [
            java_path, '-cp', f'{v_bin}{os.pathsep}{asm_cp}',
            'AlbBytecodeVerifier',
            '--target', loader,
            '--mod-jar', jar_file,
        ]
        zol_jar = ensure_zoltraak_compile_jar(loader if target_key in ('neoforge', 'forge') else target_key)
        cmd.extend(['--dep-jar', zol_jar])

        if target_key == 'neoforge':
            cmd.extend(['--libs-dir', resolve_dep_dir('libs')])
        elif target_key == 'forge':
            cmd.extend(['--libs-dir', resolve_dep_dir('libs_forge')])
            cmd.extend(['--srg-mappings', os.path.join(remapper_dir, 'mappings-srg.tiny')])
        elif target_key == 'neoforge-1.21.4':
            mc_dir = os.path.join(DEPS_CACHE, 'mc', '1.21.4')
            cmd.extend(['--dep-jar', os.path.join(mc_dir, 'client-1.21.4-named.jar')])
            cmd.extend(['--libs-dir', os.path.join(mc_dir, 'libs')])
            cmd.extend(['--libs-dir', os.path.join(DEPS_CACHE, 'neoforge-1.21.4')])
        elif loader == 'fabric':
            mc_dir = os.path.join(DEPS_CACHE, 'mc', mc_ver)
            fab_dir = os.path.join(DEPS_CACHE, 'fabric', mc_ver)
            cmd.extend(['--dep-jar', os.path.join(mc_dir, f'client-{mc_ver}-intermediary.jar')])
            cmd.extend(['--libs-dir', os.path.join(mc_dir, 'libs')])
            cmd.extend(['--libs-dir', os.path.join(fab_dir, 'intermediary')])
            for lj in glob.glob(os.path.join(fab_dir, 'fabric-loader-*.jar')):
                cmd.extend(['--dep-jar', lj])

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
        if not build_neoforge_1211():
            return False
        prod_cp = nf_classes

    libs_dir = resolve_dep_dir('libs')
    zol_jar = ensure_zoltraak_compile_jar('neoforge')
    cp_entries = [prod_cp, os.path.join(libs_dir, '*'), zol_jar]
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
        [javac_path, '-encoding', 'UTF-8', '--release', '21', '-proc:none',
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


def build_target(target_key):
    if target_key == 'api':
        return build_api()
    if target_key == 'neoforge':
        return build_neoforge_1211()
    if target_key == 'neoforge-1.21.4':
        return build_neoforge_1214()
    if target_key == 'forge':
        return build_forge()
    if target_key.startswith('fabric-'):
        return build_fabric(target_key)
    raise ValueError(f'Unknown target: {target_key}')


def main():
    parser = argparse.ArgumentParser(description='Arcane Light Bridge Multi-Loader Builder & Verifier')
    parser.add_argument('--clean', action='store_true')
    parser.add_argument('--fetch-deps', action='store_true', help='Bootstrap official MC/Fabric/NeoForge deps into deps_cache/')
    parser.add_argument('--target', choices=ALL_TARGETS + ('all',), default=None)
    parser.add_argument('--verify', action='store_true')
    parser.add_argument('--test', action='store_true')
    parser.add_argument('--unit-test', action='store_true')
    args = parser.parse_args()

    if args.fetch_deps:
        res_f = subprocess.run([sys.executable, os.path.join(BASE_DIR, 'tools', 'fetch_deps.py')])
        if res_f.returncode != 0:
            sys.exit(res_f.returncode)

    if args.unit_test:
        ok = run_python_unit_tests() and run_java_unit_tests()
        sys.exit(0 if ok else 1)

    if args.clean:
        clean_build()

    ok = True
    targets = []
    if args.target == 'all':
        targets = list(ALL_TARGETS)
    elif args.target:
        targets = [args.target]

    for t in targets:
        if not build_target(t):
            sys.exit(1)

    if args.verify or args.test:
        check_targets = targets if targets else list(ALL_TARGETS)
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
