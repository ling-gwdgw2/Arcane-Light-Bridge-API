#!/usr/bin/env python3
"""
Arcane Light Bridge — Official Multi-Loader Dependency & Mapping Bootstrapper
Fetches official Mojang client/mappings, Fabric Loader/API/Intermediary, ModMenu, and NeoForge 21.4
into git-ignored `deps_cache/`, merges Mojang ProGuard + Fabric Intermediary into unified Tiny v2
mappings via `mapping-io`, and produces Mojang-mapped (`named`) and Intermediary (`intermediary`)
compile/verification artifacts via `tiny-remapper`.

Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
"""
import argparse
import glob
import hashlib
import json
import os
import shutil
import subprocess
import sys
import urllib.request
import zipfile

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEPS_CACHE = os.path.join(BASE_DIR, 'deps_cache')
SIBLING_ZOLTRAAK_DIR = os.environ.get(
    'ZOLTRAAK_REPO_DIR',
    os.path.normpath(os.path.join(BASE_DIR, '..', 'Zoltraak Cinematic - NeoForge 1.21.1')),
)

MOJANG_MANIFEST_URL = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
FABRIC_MAVEN = 'https://maven.fabricmc.net'
TERRAFORMERS_MAVEN = 'https://maven.terraformersmc.com/releases'
NEOFORGE_MAVEN = 'https://maven.neoforged.net/releases'
MAVEN_CENTRAL = 'https://repo1.maven.org/maven2'

FABRIC_LOADER_VERSION = '0.20.1'
NEOFORGE_1214_VERSION = '21.4.161'
NEOFORGE_1214_FML_LOADER_VERSION = '6.0.18'
NEOFORGE_1214_BUS_VERSION = '8.0.5'

MC_VERSIONS = {
    '1.20.1': {
        'fabric_api': '0.92.13+1.20.1',
        'modmenu': '7.2.2',
    },
    '1.21.1': {
        'fabric_api': '0.116.19+1.21.1',
        'modmenu': '11.0.3',
    },
    '1.21.4': {
        'fabric_api': '0.119.4+1.21.4',
        'modmenu': '13.0.4',
    },
}

# Only the lightweight Fabric API modules actually used by Arcane Light Bridge
FABRIC_API_MODULES = (
    'fabric-api-base',
    'fabric-lifecycle-events-v1',
    'fabric-rendering-v1',
    'fabric-key-binding-api-v1',
    'fabric-resource-loader-v0',
    'fabric-networking-api-v1',
)

# Mojang runtime libraries needed for javac + ASM verification (skip native classifiers)
ESSENTIAL_MOJANG_LIB_PREFIXES = (
    'org.joml:joml:',
    'org.lwjgl:lwjgl:',
    'org.lwjgl:lwjgl-opengl:',
    'org.lwjgl:lwjgl-glfw:',
    'com.google.guava:guava:',
    'com.mojang:brigadier:',
    'com.mojang:datafixerupper:',
    'com.mojang:authlib:',
    'com.mojang:logging:',
    'io.netty:netty-buffer:',
    'io.netty:netty-common:',
    'com.google.code.gson:gson:',
    'org.slf4j:slf4j-api:',
    'org.jetbrains:annotations:',
    'it.unimi.dsi:fastutil:',
    'org.apache.commons:commons-lang3:',
    'commons-io:commons-io:',
)


def find_jdk_tool(name):
    java_home = os.environ.get('JAVA_HOME')
    if java_home:
        cand = os.path.join(java_home, 'bin', name + ('.exe' if os.name == 'nt' else ''))
        if os.path.isfile(cand):
            return cand
    found = shutil.which(name)
    if found:
        return found
    raise FileNotFoundError(f"JDK tool '{name}' not found")


JAVAC = find_jdk_tool('javac')
JAVA = find_jdk_tool('java')


def resolve_remapper_dir():
    for root in (BASE_DIR, SIBLING_ZOLTRAAK_DIR):
        cand = os.path.join(root, 'tools', 'remapper')
        if os.path.isdir(cand) and glob.glob(os.path.join(cand, 'tiny-remapper-*.jar')):
            return cand
    cache_remapper = os.path.join(DEPS_CACHE, 'remapper')
    os.makedirs(cache_remapper, exist_ok=True)
    needed = (
        (f'{FABRIC_MAVEN}/net/fabricmc/tiny-remapper/0.10.4/tiny-remapper-0.10.4.jar', 'tiny-remapper-0.10.4.jar'),
        (f'{FABRIC_MAVEN}/net/fabricmc/mapping-io/0.7.1/mapping-io-0.7.1.jar', 'mapping-io-0.7.1.jar'),
        (f'{MAVEN_CENTRAL}/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar', 'asm-9.7.1.jar'),
        (f'{MAVEN_CENTRAL}/org/ow2/asm/asm-commons/9.7.1/asm-commons-9.7.1.jar', 'asm-commons-9.7.1.jar'),
        (f'{MAVEN_CENTRAL}/org/ow2/asm/asm-tree/9.7.1/asm-tree-9.7.1.jar', 'asm-tree-9.7.1.jar'),
        (f'{MAVEN_CENTRAL}/org/ow2/asm/asm-analysis/9.7.1/asm-analysis-9.7.1.jar', 'asm-analysis-9.7.1.jar'),
        (f'{MAVEN_CENTRAL}/org/ow2/asm/asm-util/9.7.1/asm-util-9.7.1.jar', 'asm-util-9.7.1.jar'),
    )
    for url, fname in needed:
        download_file(url, os.path.join(cache_remapper, fname))
    return cache_remapper


def sha1_file(path):
    h = hashlib.sha1()
    with open(path, 'rb') as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def download_file(url, dst_path, expected_sha1=None):
    if os.path.isfile(dst_path):
        if not expected_sha1 or sha1_file(dst_path).lower() == expected_sha1.lower():
            return dst_path
        print(f'[Fetch] Checksum mismatch on cached {os.path.basename(dst_path)}, re-downloading...')
    os.makedirs(os.path.dirname(dst_path), exist_ok=True)
    tmp_path = dst_path + '.part'
    print(f'[Fetch] Downloading {url}')
    req = urllib.request.Request(url, headers={'User-Agent': 'ArcaneLightBridge-DepFetcher/1.2.0'})
    with urllib.request.urlopen(req, timeout=60) as resp, open(tmp_path, 'wb') as out:
        shutil.copyfileobj(resp, out)
    if expected_sha1:
        actual = sha1_file(tmp_path)
        if actual.lower() != expected_sha1.lower():
            os.remove(tmp_path)
            raise RuntimeError(f'SHA-1 mismatch for {url}: expected {expected_sha1}, got {actual}')
    os.replace(tmp_path, dst_path)
    return dst_path


def fetch_json(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'ArcaneLightBridge-DepFetcher/1.2.0'})
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode('utf-8'))


def ensure_mapping_merger_compiled(remapper_dir):
    bin_dir = os.path.join(DEPS_CACHE, 'tools_classes')
    os.makedirs(bin_dir, exist_ok=True)
    cls_file = os.path.join(bin_dir, 'MappingMerger.class')
    src_file = os.path.join(BASE_DIR, 'tools', 'MappingMerger.java')
    if os.path.isfile(cls_file) and os.path.getmtime(cls_file) >= os.path.getmtime(src_file):
        return bin_dir
    cp = os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
    res = subprocess.run(
        [JAVAC, '-encoding', 'UTF-8', '--release', '17', '-cp', cp, '-d', bin_dir, src_file],
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        raise RuntimeError(f'Failed compiling MappingMerger.java:\n{res.stderr}')
    return bin_dir


def run_tiny_remapper(remapper_dir, src_jar, dst_jar, mappings_tiny, from_ns, to_ns, classpath_jars=()):
    tiny_cp = os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
    base, ext = os.path.splitext(dst_jar)
    tmp_dst = base + '.tmp' + (ext or '.jar')
    if os.path.isdir(tmp_dst):
        shutil.rmtree(tmp_dst)
    elif os.path.exists(tmp_dst):
        os.remove(tmp_dst)
    # Clean any stray .tmp directory from earlier runs
    stray_tmp = dst_jar + '.tmp'
    if os.path.isdir(stray_tmp):
        shutil.rmtree(stray_tmp)
    elif os.path.exists(stray_tmp):
        os.remove(stray_tmp)
    cmd = [
        JAVA, '-cp', tiny_cp,
        'net.fabricmc.tinyremapper.Main',
        src_jar, tmp_dst, mappings_tiny, from_ns, to_ns,
        '--ignoreconflicts', '--fixpackageaccess',
    ] + list(classpath_jars)
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0 or not os.path.isfile(tmp_dst):
        raise RuntimeError(
            f'tiny-remapper failed ({os.path.basename(src_jar)} {from_ns}->{to_ns}):\n{res.stdout}\n{res.stderr}'
        )
    os.replace(tmp_dst, dst_jar)


def bootstrap_mc_version(mc_ver, manifest, remapper_dir, merger_bin):
    print(f'\n==================================================')
    print(f'  BOOTSTRAPPING MC {mc_ver} (Mojang + Intermediary + Fabric)')
    print(f'==================================================')
    mc_dir = os.path.join(DEPS_CACHE, 'mc', mc_ver)
    mc_libs_dir = os.path.join(mc_dir, 'libs')
    os.makedirs(mc_libs_dir, exist_ok=True)

    ver_meta_path = os.path.join(mc_dir, f'{mc_ver}.json')
    if os.path.isfile(ver_meta_path):
        with open(ver_meta_path, 'r', encoding='utf-8') as f:
            ver_meta = json.load(f)
    else:
        entry = next((v for v in manifest['versions'] if v['id'] == mc_ver), None)
        if entry is None:
            raise RuntimeError(f'Minecraft version {mc_ver} not found in Mojang manifest')
        ver_meta = fetch_json(entry['url'])
        with open(ver_meta_path, 'w', encoding='utf-8') as f:
            json.dump(ver_meta, f, indent=2)

    downloads = ver_meta['downloads']
    client_official = download_file(
        downloads['client']['url'],
        os.path.join(mc_dir, f'client-{mc_ver}-official-obf.jar'),
        expected_sha1=downloads['client'].get('sha1'),
    )
    client_proguard = download_file(
        downloads['client_mappings']['url'],
        os.path.join(mc_dir, f'client-{mc_ver}.txt'),
        expected_sha1=downloads['client_mappings'].get('sha1'),
    )

    # Download essential vanilla runtime libraries (pure JARs, skip OS native classifiers)
    for lib in ver_meta.get('libraries', []):
        name = lib.get('name', '')
        if not any(name.startswith(p) for p in ESSENTIAL_MOJANG_LIB_PREFIXES):
            continue
        artifact = lib.get('downloads', {}).get('artifact')
        if not artifact or not artifact.get('url'):
            continue
        if lib.get('classifiers') or ':natives-' in name:
            continue
        fname = os.path.basename(artifact['path'])
        download_file(artifact['url'], os.path.join(mc_libs_dir, fname), expected_sha1=artifact.get('sha1'))

    # Fetch Fabric Intermediary v2 JAR & extract mappings.tiny
    intermediary_jar = download_file(
        f'{FABRIC_MAVEN}/net/fabricmc/intermediary/{mc_ver}/intermediary-{mc_ver}-v2.jar',
        os.path.join(mc_dir, f'intermediary-{mc_ver}-v2.jar'),
    )
    intermediary_tiny = os.path.join(mc_dir, f'intermediary-{mc_ver}.tiny')
    if not os.path.isfile(intermediary_tiny):
        with zipfile.ZipFile(intermediary_jar, 'r') as zf:
            with zf.open('mappings/mappings.tiny') as src, open(intermediary_tiny, 'wb') as dst:
                shutil.copyfileobj(src, dst)

    # Merge Mojang ProGuard + Fabric Intermediary into unified Tiny v2 (official / named / intermediary)
    merged_tiny = os.path.join(mc_dir, f'mappings-merged-{mc_ver}.tiny')
    if not os.path.isfile(merged_tiny):
        cp = merger_bin + os.pathsep + os.pathsep.join(glob.glob(os.path.join(remapper_dir, '*.jar')))
        res = subprocess.run(
            [JAVA, '-cp', cp, 'MappingMerger', client_proguard, intermediary_tiny, merged_tiny],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            raise RuntimeError(f'MappingMerger failed for {mc_ver}:\n{res.stdout}\n{res.stderr}')
        print(res.stdout.strip())

    # Remap obfuscated client JAR -> Mojang named & Fabric intermediary
    mc_lib_jars = sorted(glob.glob(os.path.join(mc_libs_dir, '*.jar')))
    client_named = os.path.join(mc_dir, f'client-{mc_ver}-named.jar')
    if not os.path.isfile(client_named):
        print(f'[Remap] Creating Mojang-mapped {os.path.basename(client_named)}...')
        run_tiny_remapper(remapper_dir, client_official, client_named, merged_tiny, 'official', 'named', mc_lib_jars)

    client_interm = os.path.join(mc_dir, f'client-{mc_ver}-intermediary.jar')
    if not os.path.isfile(client_interm):
        print(f'[Remap] Creating Intermediary-mapped {os.path.basename(client_interm)}...')
        run_tiny_remapper(remapper_dir, client_official, client_interm, intermediary_tiny, 'official', 'intermediary', mc_lib_jars)

    # Fetch Fabric Loader + Fabric API fat JAR (extract needed modules) + ModMenu
    fab_dir = os.path.join(DEPS_CACHE, 'fabric', mc_ver)
    fab_interm_dir = os.path.join(fab_dir, 'intermediary')
    fab_named_dir = os.path.join(fab_dir, 'named')
    os.makedirs(fab_interm_dir, exist_ok=True)
    os.makedirs(fab_named_dir, exist_ok=True)

    loader_jar = download_file(
        f'{FABRIC_MAVEN}/net/fabricmc/fabric-loader/{FABRIC_LOADER_VERSION}/fabric-loader-{FABRIC_LOADER_VERSION}.jar',
        os.path.join(fab_dir, f'fabric-loader-{FABRIC_LOADER_VERSION}.jar'),
    )

    fapi_ver = MC_VERSIONS[mc_ver]['fabric_api']
    fapi_fat_jar = download_file(
        f'{FABRIC_MAVEN}/net/fabricmc/fabric-api/fabric-api/{fapi_ver}/fabric-api-{fapi_ver}.jar',
        os.path.join(fab_dir, f'fabric-api-{fapi_ver}.jar'),
    )
    extracted_modules = []
    with zipfile.ZipFile(fapi_fat_jar, 'r') as zf:
        for entry_name in zf.namelist():
            if not entry_name.startswith('META-INF/jars/') or not entry_name.endswith('.jar'):
                continue
            base = os.path.basename(entry_name)
            matched = any(base.startswith(mod + '-') for mod in FABRIC_API_MODULES)
            if not matched:
                continue
            dst_mod = os.path.join(fab_interm_dir, base)
            if not os.path.isfile(dst_mod):
                with zf.open(entry_name) as src, open(dst_mod, 'wb') as dst:
                    shutil.copyfileobj(src, dst)
            extracted_modules.append(dst_mod)

    if len(extracted_modules) < len(FABRIC_API_MODULES):
        raise RuntimeError(
            f'Expected {len(FABRIC_API_MODULES)} Fabric API modules for {mc_ver}, found {len(extracted_modules)}: '
            f'{[os.path.basename(p) for p in extracted_modules]}'
        )

    mm_ver = MC_VERSIONS[mc_ver]['modmenu']
    modmenu_interm = download_file(
        f'{TERRAFORMERS_MAVEN}/com/terraformersmc/modmenu/{mm_ver}/modmenu-{mm_ver}.jar',
        os.path.join(fab_interm_dir, f'modmenu-{mm_ver}.jar'),
    )

    # Remap Fabric API modules + ModMenu from intermediary -> named (for Mojmap compilation)
    all_interm_to_remap = sorted(extracted_modules) + [modmenu_interm]
    remap_cp = [client_interm, loader_jar] + mc_lib_jars + all_interm_to_remap
    for src_mod in all_interm_to_remap:
        dst_named = os.path.join(fab_named_dir, os.path.basename(src_mod))
        if not os.path.isfile(dst_named):
            print(f'[Remap] {os.path.basename(src_mod)} (intermediary -> named)...')
            cp_without_self = [p for p in remap_cp if p != src_mod]
            run_tiny_remapper(remapper_dir, src_mod, dst_named, merged_tiny, 'intermediary', 'named', cp_without_self)

    print(f'[OK] MC {mc_ver} bootstrapped ({len(mc_lib_jars)} vanilla libs, {len(all_interm_to_remap)} Fabric/ModMenu modules)')


def bootstrap_neoforge_1214():
    print('\n==================================================')
    print(f'  BOOTSTRAPPING NEOFORGE 1.21.4 ({NEOFORGE_1214_VERSION})')
    print('==================================================')
    nf_dir = os.path.join(DEPS_CACHE, 'neoforge-1.21.4')
    os.makedirs(nf_dir, exist_ok=True)
    artifacts = (
        (
            f'{NEOFORGE_MAVEN}/net/neoforged/neoforge/{NEOFORGE_1214_VERSION}/neoforge-{NEOFORGE_1214_VERSION}-universal.jar',
            f'neoforge-{NEOFORGE_1214_VERSION}-universal.jar',
        ),
        (
            f'{NEOFORGE_MAVEN}/net/neoforged/fancymodloader/loader/{NEOFORGE_1214_FML_LOADER_VERSION}/loader-{NEOFORGE_1214_FML_LOADER_VERSION}.jar',
            f'loader-{NEOFORGE_1214_FML_LOADER_VERSION}.jar',
        ),
        (
            f'{NEOFORGE_MAVEN}/net/neoforged/bus/{NEOFORGE_1214_BUS_VERSION}/bus-{NEOFORGE_1214_BUS_VERSION}.jar',
            f'bus-{NEOFORGE_1214_BUS_VERSION}.jar',
        ),
        (
            f'{NEOFORGE_MAVEN}/net/neoforged/mergetool/2.0.0/mergetool-2.0.0-api.jar',
            'mergetool-2.0.0-api.jar',
        ),
    )
    for url, fname in artifacts:
        download_file(url, os.path.join(nf_dir, fname))
    print(f'[OK] NeoForge 1.21.4 bootstrapped in {nf_dir}')


def fetch_all(versions=None):
    remapper_dir = resolve_remapper_dir()
    merger_bin = ensure_mapping_merger_compiled(remapper_dir)
    manifest_cache = os.path.join(DEPS_CACHE, 'version_manifest_v2.json')
    if os.path.isfile(manifest_cache):
        with open(manifest_cache, 'r', encoding='utf-8') as f:
            manifest = json.load(f)
    else:
        os.makedirs(DEPS_CACHE, exist_ok=True)
        manifest = fetch_json(MOJANG_MANIFEST_URL)
        with open(manifest_cache, 'w', encoding='utf-8') as f:
            json.dump(manifest, f)

    target_vers = versions if versions else list(MC_VERSIONS.keys())
    for v in target_vers:
        bootstrap_mc_version(v, manifest, remapper_dir, merger_bin)
    if '1.21.4' in target_vers:
        bootstrap_neoforge_1214()
    print('\n[SUCCESS] All dependencies & merged mappings are ready in deps_cache/.')


def main():
    parser = argparse.ArgumentParser(description='Bootstrap official MC/Fabric/NeoForge dependencies into deps_cache/')
    parser.add_argument('--versions', nargs='+', choices=tuple(MC_VERSIONS.keys()), default=None)
    args = parser.parse_args()
    fetch_all(args.versions)


if __name__ == '__main__':
    main()
