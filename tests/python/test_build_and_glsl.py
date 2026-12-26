#!/usr/bin/env python3
"""
Python Unit Tests for Arcane Light Bridge Build Adaptation, GLSL Veil/SPIR-V Safety,
OpenGL/Vulkan Contract Parity, and Declarative Patch Recipes.

Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
"""
import json
import math
import os
import re
import struct
import sys
import unittest

ROOT_DIR = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

import build_multiloader as bm  # noqa: E402


class TestBuildAndGlsl(unittest.TestCase):
    def test_decoupled_config_and_mc_version_compat_overlays(self):
        """Verifies zero ModConfigSpec/ForgeConfigSpec references and clean per-MC-version McClientCompat shims."""
        cfg_path = os.path.join(
            ROOT_DIR, 'src', 'main', 'java', 'com', 'frierenflight', 'arcanelight', 'config', 'ArcaneLightConfig.java'
        )
        with open(cfg_path, 'r', encoding='utf-8') as f:
            cfg_src = f.read()
        cfg_code = re.sub(r'/\*.*?\*/', '', cfg_src, flags=re.S)
        cfg_code = re.sub(r'//[^\n]*', '', cfg_code)
        self.assertNotIn('ModConfigSpec', cfg_code)
        self.assertNotIn('ForgeConfigSpec', cfg_code)
        self.assertNotIn('nightconfig', cfg_code.lower())
        self.assertIn('serializeToml()', cfg_code)
        self.assertIn('ATOMIC_MOVE', cfg_code)

        compat_1201 = os.path.join(
            ROOT_DIR, 'versions', '1.20.1', 'src', 'main', 'java',
            'com', 'frierenflight', 'arcanelight', 'client', 'McClientCompat.java'
        )
        compat_1211 = os.path.join(
            ROOT_DIR, 'src', 'main', 'java',
            'com', 'frierenflight', 'arcanelight', 'client', 'McClientCompat.java'
        )
        compat_1214 = os.path.join(
            ROOT_DIR, 'versions', '1.21.4', 'src', 'main', 'java',
            'com', 'frierenflight', 'arcanelight', 'client', 'McClientCompat.java'
        )
        with open(compat_1201, 'r', encoding='utf-8') as f:
            s20 = f.read()
        with open(compat_1211, 'r', encoding='utf-8') as f:
            s21 = f.read()
        with open(compat_1214, 'r', encoding='utf-8') as f:
            s214 = f.read()

        self.assertIn('new ResourceLocation(namespace, path)', s20)
        self.assertNotIn('fromNamespaceAndPath', s20)
        self.assertIn('ResourceLocation.fromNamespaceAndPath(namespace, path)', s21)
        self.assertIn('level.getMinBuildHeight()', s21)
        self.assertIn('level.getMinY()', s214)
        self.assertIn('level.getMaxY() + 1', s214)
        self.assertNotIn('getMinBuildHeight', s214)

    def test_all_production_glsl_includes_safe(self):
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        for fname in bm.GLSL_INCLUDES:
            path = os.path.join(glsl_dir, fname)
            self.assertTrue(os.path.isfile(path), f'Missing {fname}')
            with open(path, 'r', encoding='utf-8') as f:
                src = f.read()
            issues = bm.check_glsl_veil_and_spirv_safety(src, fname)
            self.assertEqual([], issues, f'{fname} failed safety check: {issues}')

    def test_glsl_checker_catches_veil_and_spirv_hazards(self):
        bad_ternary = '#ifndef X\n#define X\nfloat f(float a) { return a * (a > 0.0 ? 1.0 : 0.0); }\n#endif\n'
        issues_t = bm.check_glsl_veil_and_spirv_safety(bad_ternary, 'bad_ternary.glsl')
        self.assertTrue(any('Veil AST' in i for i in issues_t), f'Expected Veil ternary error, got {issues_t}')

        bad_tex2d = '#ifndef X\n#define X\nvec4 f(sampler2D s, vec2 uv) { return texture2D(s, uv); }\n#endif\n'
        issues_tex = bm.check_glsl_veil_and_spirv_safety(bad_tex2d, 'bad_tex.glsl')
        self.assertTrue(any('texture2D' in i for i in issues_tex), f'Expected texture2D error, got {issues_tex}')

        no_guard = 'float f() { return 1.0; }\n'
        issues_g = bm.check_glsl_veil_and_spirv_safety(no_guard, 'no_guard.glsl')
        self.assertTrue(any('include guard' in i for i in issues_g))

    def test_opengl_and_vulkan_binding_parity(self):
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_binding_gl.glsl'), 'r', encoding='utf-8') as f:
            gl_src = f.read()
        with open(os.path.join(glsl_dir, 'alb_binding_vk.glsl'), 'r', encoding='utf-8') as f:
            vk_src = f.read()

        for sym in (
            'albFetchVec4', 'albFetchVoxelSlabByte', 'albFetchMacroSlabByte', 'albTestByteBit', 'albTestMaskBit24',
            'albHasFeatureFlag', 'albFetchTileMask', 'albFetchExtTileMask',
            'albFetchXzGridMask0', 'albFetchXzGridMask1',
            'albFetchVoxelToroidal', 'albFetchVoxel',
            'albSampleDepth', 'albLinearizeDepth', 'albProjectViewToScreen', 'albIsDepthOccluded',
        ):
            self.assertIn(sym, gl_src)
            self.assertIn(sym, vk_src)

        self.assertIn('texelFetch(albLightTex', gl_src)
        self.assertIn('#if __VERSION__ >= 130', gl_src)
        self.assertIn('/ 8.0', gl_src)
        self.assertIn('vec4 albData[512]', vk_src)
        self.assertIn('std430', vk_src)
        self.assertIn('sampledDepth - rayDepth', vk_src)
        self.assertIn('0.5 - ndc.y * 0.5', vk_src)

    def test_combined_glsl_includes_have_zero_redefinitions(self):
        """Simulates #ifndef/#define preprocessing when binding + pbr + volumetric are included together."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        for binding_file in ('alb_binding_gl.glsl', 'alb_binding_vk.glsl'):
            defines = set()
            active_lines = []
            for inc in (binding_file, 'alb_eval_pbr.glsl', 'alb_volumetric.glsl'):
                with open(os.path.join(glsl_dir, inc), 'r', encoding='utf-8') as f:
                    stack = [True]
                    for line in f:
                        s = line.strip()
                        if s.startswith('#ifndef '):
                            macro = s.split()[1]
                            stack.append(stack[-1] and (macro not in defines))
                        elif s.startswith('#ifdef '):
                            macro = s.split()[1]
                            stack.append(stack[-1] and (macro in defines))
                        elif s.startswith('#endif'):
                            if len(stack) > 1:
                                stack.pop()
                        elif s.startswith('#define ') and stack[-1]:
                            defines.add(s.split()[1])
                        elif stack[-1]:
                            active_lines.append(line)
            combined = ''.join(active_lines)
            consts = re.findall(r'(?m)^\s*const\s+\w+\s+([A-Za-z_][A-Za-z0-9_]*)\s*=', combined)
            self.assertEqual(
                len(consts), len(set(consts)),
                f'Duplicate GLSL const definitions when combining {binding_file} + pbr + volumetric: {consts}',
            )

    def test_patch_recipes_valid_and_zero_third_party_code(self):
        patch_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'patches')
        expected_stages = {
            'bliss': 'AFTER_SKY',
            'complementary': 'AFTER_SKY',
            'bsl': 'AFTER_SKY',
            'photon': 'AFTER_SKY',
            'solas': 'AFTER_SKY',
            'makeup': 'AFTER_SKY',
        }
        self.assertEqual(set(bm.PATCH_RECIPES), set(expected_stages.keys()))
        for fam, stage in expected_stages.items():
            with open(os.path.join(patch_dir, f'{fam}.json'), 'r', encoding='utf-8') as f:
                data = json.load(f)
            self.assertEqual(fam, data['packFamily'])
            self.assertEqual(stage, data['uploadStage'])
            self.assertGreaterEqual(len(data['rules']), 3)
            if fam == 'photon':
                self.assertIn('deferred', data['propertiesStages'])
            for rule in data['rules']:
                self.assertTrue(rule.get('guardMarker'), f'{fam}/{rule["id"]} missing guardMarker')
                for anch in rule['anchors']:
                    atype = anch.get('type', 'REGEX').upper()
                    if atype in ('REGEX', 'BRACE_BLOCK_START', 'BRACE_BLOCK_END'):
                        re.compile(anch['pattern'])
                # Also verify injected snippets themselves obey Veil AST ternary and SPIR-V rules
                snippet = '#ifndef S\n#define S\n' + rule['snippet'] + '\n#endif\n'
                self.assertEqual([], bm.check_glsl_veil_and_spirv_safety(snippet, f"{fam}:{rule['id']}"))

    def test_glsl120_bit_decoding_zero_ulp_error(self):
        """Audit C-3: GLSL 120 bit extraction avoids SFU exp2()/rcp() and has 0 ULP error across all bits."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_binding_gl.glsl'), 'r', encoding='utf-8') as f:
            gl_src = f.read()

        # Static audit: GLSL 120 bit functions must not rely on exp2() / division
        for fn_name in ('albTestByteBit', 'albTestMaskBit24', 'albHasFeatureFlag'):
            m = re.search(rf'bool\s+{fn_name}\s*\([^)]*\)\s*\{{(.*?)\n\}}', gl_src, re.S)
            self.assertIsNotNone(m, f'Missing function {fn_name} in alb_binding_gl.glsl')
            body = m.group(1)
            self.assertNotIn('exp2(', body, f'{fn_name} must not use SFU exp2() in GLSL 120 path')

        # IEEE-754 float32 exact binary halving (* 0.5 / exact 2^-k) simulation under -1/+1 ULP stress
        def f32(x):
            return struct.unpack('<f', struct.pack('<f', float(x)))[0]

        def ulp_minus(x):
            return f32(math.nextafter(f32(x), -math.inf)) if x != 0.0 else f32(0.0)

        def ulp_plus(x):
            return f32(math.nextafter(f32(x), math.inf))

        def test_bit_exact_pow2(val_f32, bit, is_mask24=False, ulp_mode=0):
            # Exact mirror of alb_binding_gl.glsl GLSL 120 branch (binary power-of-2 multiplications)
            v = f32(val_f32)
            if not is_mask24:
                if ulp_mode < 0:
                    v = f32(math.floor(f32(ulp_minus(v)) + 0.5))
                elif ulp_mode > 0:
                    v = f32(math.floor(f32(ulp_plus(v)) + 0.5))
                else:
                    v = f32(math.floor(f32(v + 0.5)))
            b = bit
            if is_mask24 or bit >= 8:
                if b >= 16:
                    v = f32(f32(v * 0.00390625) * 0.00390625)
                    b -= 16
                if b >= 8:
                    v = f32(v * 0.00390625)
                    b -= 8
            if b >= 4:
                v = f32(v * 0.0625)
                b -= 4
            if b >= 2:
                v = f32(v * 0.25)
                b -= 2
            if b >= 1:
                v = f32(v * 0.5)
            shifted = f32(math.floor(v))
            return f32(shifted - f32(2.0 * math.floor(f32(shifted * 0.5)))) > 0.5

        # 1. Exhaustively test all 2,048 (byte, bit) pairs under exact, -1 ULP, and +1 ULP
        for ulp_mode in (-1, 0, 1):
            for b in range(256):
                for bit in range(8):
                    expected = ((b >> bit) & 1) != 0
                    got = test_bit_exact_pow2(float(b), bit, is_mask24=False, ulp_mode=ulp_mode)
                    self.assertEqual(expected, got, f'albTestByteBit mismatch b={b} bit={bit} ulp={ulp_mode}')

        # 2. Test all 24 single-bit masks + multi-bit edge masks across all 24 bits
        masks = [0, 1, 2, 0x555555, 0xAAAAAA, 0x7FFFFF, 0x800000, 0xFFFFFE, 0xFFFFFF, 0x123456, 0xF0F0F0]
        masks.extend([1 << i for i in range(24)])
        for mask in masks:
            for bit in range(24):
                expected = ((mask >> bit) & 1) != 0
                got = test_bit_exact_pow2(float(mask), bit, is_mask24=True, ulp_mode=0)
                self.assertEqual(expected, got, f'albTestMaskBit24 mismatch mask=0x{mask:06X} bit={bit}')

        # 3. Test albHasFeatureFlag across full ABI v2.0 8-bit [0..255] range under exact, -1 ULP, and +1 ULP
        for flags in range(256):
            for bit in range(8):
                expected = ((flags >> bit) & 1) != 0
                for ulp_mode in (-1, 0, 1):
                    got = test_bit_exact_pow2(float(flags), bit, is_mask24=False, ulp_mode=ulp_mode)
                    self.assertEqual(expected, got, f'albHasFeatureFlag mismatch flags={flags} bit={bit} ulp={ulp_mode}')

    def test_capsule_reflection_closest_point_no_behind_surface_dropout(self):
        """Audit C-2: albClosestPointOnSegmentToRay must use half-ray (s >= 0) / Karis representative point."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_eval_pbr.glsl'), 'r', encoding='utf-8') as f:
            pbr_src = f.read()

        m = re.search(r'vec3\s+albClosestPointOnSegmentToRay\s*\([^)]*\)\s*\{(.*?)\n\}', pbr_src, re.S)
        self.assertIsNotNone(m, 'Missing albClosestPointOnSegmentToRay in alb_eval_pbr.glsl')
        body = m.group(1)
        # Ensure the old unbounded infinite-line formula without s >= 0 check is gone
        self.assertNotIn('float t = (rDotL0 * rDotLd - l0DotLd) / denom;', body,
                         'Old infinite-line formula without half-ray clamp must be replaced')

        # Karis tube-light representative point / half-ray simulation over horizontal beam above water
        def dot3(u, v):
            return u[0] * v[0] + u[1] * v[1] + u[2] * v[2]

        def sub3(u, v):
            return (u[0] - v[0], u[1] - v[1], u[2] - v[2])

        def add3(u, v):
            return (u[0] + v[0], u[1] + v[1], u[2] + v[2])

        def mul3(u, s):
            return (u[0] * s, u[1] * s, u[2] * s)

        def norm3(u):
            l = math.sqrt(max(dot3(u, u), 1e-12))
            return (u[0] / l, u[1] / l, u[2] / l)

        def karis_half_ray_closest(a, b, r_dir):
            # Exact mirror of alb_eval_pbr.glsl albClosestPointOnSegmentToRay
            ld = sub3(b, a)
            ld_len_sq = dot3(ld, ld)
            if ld_len_sq <= 1e-5:
                return a
            a_len_sq = dot3(a, a)
            a_dot_ld = dot3(a, ld)
            r_dot_a = dot3(r_dir, a)
            r_dot_ld = dot3(r_dir, ld)

            cos_a = r_dot_a / math.sqrt(max(a_len_sq, 1e-8))
            b_len_sq = dot3(b, b)
            cos_b = dot3(r_dir, b) / math.sqrt(max(b_len_sq, 1e-8))

            best_p, best_cos, best_len_sq = a, cos_a, a_len_sq
            if cos_b > best_cos + 1e-5 or (abs(cos_b - best_cos) <= 1e-5 and b_len_sq < best_len_sq):
                best_p, best_cos, best_len_sq = b, cos_b, b_len_sq

            denom = r_dot_ld * a_dot_ld - r_dot_a * ld_len_sq
            if abs(denom) > 1e-6:
                t_star = (r_dot_a * a_dot_ld - r_dot_ld * a_len_sq) / denom
                if 0.0 < t_star < 1.0:
                    p_star = add3(a, mul3(ld, t_star))
                    p_len_sq = dot3(p_star, p_star)
                    cos_p = dot3(r_dir, p_star) / math.sqrt(max(p_len_sq, 1e-8))
                    if cos_p > best_cos + 1e-5 or (abs(cos_p - best_cos) <= 1e-5 and p_len_sq < best_len_sq):
                        best_p = p_star
            return best_p

        # Horizontal beam spanning front & behind surface along Z over a lake
        a = (-2.0, 1.5, -12.0)
        b = (2.0, 1.5, 8.0)
        for angle_deg in range(-75, 76, 5):
            rad = math.radians(angle_deg)
            for pitch_deg in (5, 15, 30, 50):
                pr = math.radians(pitch_deg)
                r_dir = norm3((math.sin(rad) * math.cos(pr), math.sin(pr), -math.cos(rad) * math.cos(pr)))
                if max(dot3(a, r_dir), dot3(b, r_dir)) <= 0.0:
                    continue
                p = karis_half_ray_closest(a, b, r_dir)
                self.assertGreater(dot3(p, r_dir), 0.0,
                                   f'Closest point fell behind reflection hemisphere (s <= 0) at yaw={angle_deg}, pitch={pitch_deg}')

    def test_no_unguarded_pow_zero_hazards_in_glsl_and_recipes(self):
        """Audit H-10: Prevent GLSL 8.2 pow(0.0, y) NaN undefined behavior in all GLSL files and recipes."""
        pow_zero_max_re = re.compile(r'\bpow\s*\(\s*max\s*\([^,]+,\s*(?:vec\d\s*\(\s*)?0(?:\.0+)?\s*\)?\s*\)')
        pow_zero_clamp_re = re.compile(r'\bpow\s*\(\s*clamp\s*\([^,]+,\s*(?:vec\d\s*\(\s*)?0(?:\.0+)?\s*\)?\s*,')

        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        for fname in bm.GLSL_INCLUDES:
            with open(os.path.join(glsl_dir, fname), 'r', encoding='utf-8') as f:
                src = f.read()
            stripped = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
            stripped = re.sub(r'//[^\n]*', '', stripped)
            self.assertIsNone(pow_zero_max_re.search(stripped), f'Unguarded pow(max(..., 0.0)) in {fname}')
            self.assertIsNone(pow_zero_clamp_re.search(stripped), f'Unguarded pow(clamp(..., 0.0, ...)) in {fname}')

        patch_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'patches')
        for fam in bm.PATCH_RECIPES:
            with open(os.path.join(patch_dir, f'{fam}.json'), 'r', encoding='utf-8') as f:
                data = json.load(f)
            for rule in data['rules']:
                snip = re.sub(r'/\*.*?\*/', '', rule.get('snippet', ''), flags=re.S)
                snip = re.sub(r'//[^\n]*', '', snip)
                self.assertIsNone(pow_zero_max_re.search(snip), f'Unguarded pow(max(..., 0.0)) in {fam}:{rule["id"]}')
                self.assertIsNone(pow_zero_clamp_re.search(snip), f'Unguarded pow(clamp(..., 0.0, ...)) in {fam}:{rule["id"]}')

    def test_forward_only_recipes_contact_shadows_and_requires_rule(self):
        """Audits L-4 & H-12: forward-only recipes disable supportsContactShadows; optional inject rules set requiresRule."""
        patch_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'patches')
        forward_only = {'bsl', 'complementary', 'makeup', 'solas'}
        deferred_packs = {'bliss', 'photon'}
        for fam in bm.PATCH_RECIPES:
            with open(os.path.join(patch_dir, f'{fam}.json'), 'r', encoding='utf-8') as f:
                data = json.load(f)
            if fam in forward_only:
                self.assertFalse(data.get('supportsContactShadows', True),
                                 f'Forward-only recipe {fam}.json must set supportsContactShadows=false')
            if fam in deferred_packs:
                self.assertTrue(data.get('supportsContactShadows', False),
                                f'Deferred recipe {fam}.json must set supportsContactShadows=true')
            rule_ids = {r['id'] for r in data['rules']}
            for rule in data['rules']:
                req = rule.get('requiresRule', '')
                if req:
                    self.assertIn(req, rule_ids, f'{fam}/{rule["id"]} requiresRule "{req}" not found in recipe')
                if rule.get('optional') and rule['id'].endswith('_inject'):
                    self.assertTrue(req, f'Optional inject rule {fam}/{rule["id"]} must declare requiresRule')

    def test_forge_fabric_and_neoforge_1214_manifests(self):
        """Verifies Forge displayTest, Fabric fabric.mod.json template, NeoForge 1.21.4 manifest, and 7 targets."""
        forge_toml = os.path.join(ROOT_DIR, 'forge', 'src', 'main', 'resources', 'META-INF', 'mods.toml')
        with open(forge_toml, 'r', encoding='utf-8') as f:
            toml_text = f.read()
        self.assertIn('displayTest="IGNORE_ALL_VERSION"', toml_text,
                      'Forge 1.20.1 mods.toml must set displayTest="IGNORE_ALL_VERSION" for client-only multiplayer compat')
        for fam_name in ('Bliss', 'Complementary', 'BSL', 'Photon', 'Solas', 'MakeUp'):
            self.assertIn(fam_name, toml_text, f'Forge mods.toml description should mention {fam_name}')

        fab_json_path = os.path.join(ROOT_DIR, 'fabric', 'src', 'main', 'resources', 'fabric.mod.json')
        with open(fab_json_path, 'r', encoding='utf-8') as f:
            fab_meta = json.load(f)
        self.assertEqual('arcanelight_bridge', fab_meta['id'])
        self.assertEqual('Apache-2.0', fab_meta['license'])
        self.assertEqual('logo.png', fab_meta['icon'])
        self.assertEqual('client', fab_meta['environment'])
        self.assertIn('client', fab_meta['entrypoints'])
        self.assertIn('modmenu', fab_meta['entrypoints'])

        nf1214_toml = os.path.join(ROOT_DIR, 'neoforge-1.21.4', 'src', 'main', 'resources', 'META-INF', 'neoforge.mods.toml')
        with open(nf1214_toml, 'r', encoding='utf-8') as f:
            nf1214_text = f.read()
        self.assertIn('versionRange="[1.21.4,1.21.5)"', nf1214_text)
        self.assertIn('versionRange="[21.4,)"', nf1214_text)
        self.assertIn('logoFile="logo.png"', nf1214_text)

        self.assertEqual(
            ('api', 'neoforge', 'forge', 'fabric-1.21.1', 'fabric-1.20.1', 'neoforge-1.21.4', 'fabric-1.21.4'),
            bm.ALL_TARGETS,
        )

    def test_abi_v20_spot_and_area_mrp_glsl_math_and_symbols(self):
        """Verifies ABI v2.0 Spot Cone & Disc/Ring/Rect Analytical MRP functions exist and are NaN-free."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_eval_pbr.glsl'), 'r', encoding='utf-8') as f:
            pbr_src = f.read()
        with open(os.path.join(glsl_dir, 'alb_volumetric.glsl'), 'r', encoding='utf-8') as f:
            vol_src = f.read()

        for fn in ('albSpotConeAttenuation', 'albClampPointToAreaShape', 'albAreaSpecPoint', 'albAreaEffSoftRadius'):
            self.assertIn(fn, pbr_src, f'Missing ABI v2.0 helper {fn} in alb_eval_pbr.glsl')
        for fn in ('albVolSpotConeFalloff', 'albVolAreaClosestPoint'):
            self.assertIn(fn, vol_src, f'Missing ABI v2.0 volumetric helper {fn} in alb_volumetric.glsl')
        self.assertIn('ALB_REFL_BOUNDS_OFFSET', pbr_src)
        self.assertIn('albFetchXzGridMask0', pbr_src)
        self.assertIn('albFetchXzGridMask1', pbr_src)

        def clamp_area(rel, n, t, outer_w, shape_param):
            d = rel[0]*n[0] + rel[1]*n[1] + rel[2]*n[2]
            inp = (rel[0] - n[0]*d, rel[1] - n[1]*d, rel[2] - n[2]*d)
            if shape_param < -1e-4:
                b = (n[1]*t[2] - n[2]*t[1], n[2]*t[0] - n[0]*t[2], n[0]*t[1] - n[1]*t[0])
                hh = -shape_param
                u = max(-outer_w, min(outer_w, inp[0]*t[0] + inp[1]*t[1] + inp[2]*t[2]))
                v = max(-hh, min(hh, inp[0]*b[0] + inp[1]*b[1] + inp[2]*b[2]))
                return (t[0]*u + b[0]*v, t[1]*u + b[1]*v, t[2]*u + b[2]*v)
            r_len = math.sqrt(inp[0]**2 + inp[1]**2 + inp[2]**2)
            inner_r = max(shape_param, 0.0)
            if r_len <= 1e-5:
                return (t[0]*inner_r, t[1]*inner_r, t[2]*inner_r) if inner_r > 1e-4 else (0.0, 0.0, 0.0)
            cr = max(inner_r, min(outer_w, r_len))
            s = cr / r_len
            return (inp[0]*s, inp[1]*s, inp[2]*s)

        # Ring center-axis point (0, -2, 0) under horizontal ring (inner=1.2, outer=2.0) -> clamps cleanly to rim r=1.2
        p_ring_axis = clamp_area((0.0, -2.0, 0.0), (0.0, 1.0, 0.0), (1.0, 0.0, 0.0), 2.0, 1.2)
        self.assertAlmostEqual(math.hypot(p_ring_axis[0], p_ring_axis[2]), 1.2, places=5)
        self.assertAlmostEqual(p_ring_axis[1], 0.0, places=5)

        # Disc center-axis point -> stays at (0, 0, 0)
        p_disc_axis = clamp_area((0.0, -2.0, 0.0), (0.0, 1.0, 0.0), (1.0, 0.0, 0.0), 2.0, 0.0)
        self.assertEqual((0.0, 0.0, 0.0), p_disc_axis)

        # Rect clamping (halfW=1.5, halfH=2.5 on XY plane, normal=(0,0,1), tangent=(1,0,0))
        p_rect = clamp_area((10.0, -8.0, 3.0), (0.0, 0.0, 1.0), (1.0, 0.0, 0.0), 1.5, -2.5)
        self.assertAlmostEqual(p_rect[0], 1.5, places=5)
        self.assertAlmostEqual(p_rect[1], -2.5, places=5)
        self.assertAlmostEqual(p_rect[2], 0.0, places=5)

    def test_abi_v20_audit_glsl_and_ui_regressions(self):
        """Regression tests for ABI v2.0 audit fixes (H-1, H-2, H-3, M-2, M-5, L-3)."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_eval_pbr.glsl'), 'r', encoding='utf-8') as f:
            pbr_src = f.read()
        with open(os.path.join(glsl_dir, 'alb_volumetric.glsl'), 'r', encoding='utf-8') as f:
            vol_src = f.read()
        screen_path = os.path.join(
            ROOT_DIR, 'src', 'main', 'java', 'com', 'frierenflight', 'arcanelight',
            'client', 'gui', 'PatcherScreen.java'
        )
        with open(screen_path, 'r', encoding='utf-8') as f:
            screen_src = f.read()

        # H-1: Spot volumetric uses interval-clamped stratified [sLo, sHi] + spanRatio (no boundary tap stacking)
        self.assertIn('float spanRatio = clamp(segSpan / max(2.0 * span, 0.1), 0.0, 1.0);', vol_src)
        self.assertIn('float sTap = mix(sLo, sHi, frac);', vol_src)
        self.assertNotIn('float sTap = clamp(sMid + off', vol_src)

        # H-2: albAreaSpecPoint is C1-continuous across planeDist==0 and bounded at grazing angles (<=256)
        self.assertIn('float tClamped = min(tHit, 256.0);', pbr_src)
        self.assertIn('float hitBlend = planeBlend * angleBlend * distBlend;', pbr_src)
        # Mirror reflection Area lights apply smooth sideFade and emitFacing
        refl_tail = pbr_src[pbr_src.index('vec3 albEvaluateMirrorReflection'):]
        self.assertIn('sideFade = smoothstep(-0.02, 0.08, sideDot);', refl_tail)
        self.assertIn('float atten = albWindowAttenuation(dist, maxR, softR + 0.45) * sideFade * emitFacing;', refl_tail)

        # Mathematical C1 continuity check for albAreaSpecPoint across planeDist = +1e-3, 0, -1e-3
        def smoothstep(e0, e1, x):
            t = max(0.0, min(1.0, (x - e0) / (e1 - e0)))
            return t * t * (3.0 - 2.0 * t)

        def area_spec_pt(p_rel, r_dir, center, n_l, t_vec, outer_w, shape_param):
            denom = r_dir[0]*n_l[0] + r_dir[1]*n_l[1] + r_dir[2]*n_l[2]
            c_minus_p = (center[0]-p_rel[0], center[1]-p_rel[1], center[2]-p_rel[2])
            plane_dist = c_minus_p[0]*n_l[0] + c_minus_p[1]*n_l[1] + c_minus_p[2]*n_l[2]
            t_fb = max(0.0, min(256.0, c_minus_p[0]*r_dir[0] + c_minus_p[1]*r_dir[1] + c_minus_p[2]*r_dir[2]))
            best = (p_rel[0] + r_dir[0]*t_fb - center[0],
                    p_rel[1] + r_dir[1]*t_fb - center[1],
                    p_rel[2] + r_dir[2]*t_fb - center[2])
            if abs(denom) > 1e-3:
                t_hit = plane_dist / denom
                if t_hit > 0.0:
                    t_c = min(t_hit, 256.0)
                    hit = (p_rel[0] + r_dir[0]*t_c - center[0],
                           p_rel[1] + r_dir[1]*t_c - center[1],
                           p_rel[2] + r_dir[2]*t_c - center[2])
                    hb = (smoothstep(0.0, 0.12, abs(plane_dist))
                          * smoothstep(0.001, 0.04, abs(denom))
                          * (1.0 - smoothstep(96.0, 256.0, t_c)))
                    best = tuple(best[i] * (1.0 - hb) + hit[i] * hb for i in range(3))
            # Clamp to ring
            d = best[0]*n_l[0] + best[1]*n_l[1] + best[2]*n_l[2]
            inp = (best[0] - n_l[0]*d, best[1] - n_l[1]*d, best[2] - n_l[2]*d)
            r_len = math.sqrt(inp[0]**2 + inp[1]**2 + inp[2]**2)
            cr = max(shape_param, min(outer_w, r_len))
            clamped = (t_vec[0]*shape_param, t_vec[1]*shape_param, t_vec[2]*shape_param) if r_len <= 1e-5 else tuple(inp[i]*cr/r_len for i in range(3))
            return tuple(center[i] + clamped[i] for i in range(3))

        r_up = (0.6, 0.8, 0.0)
        p_pos = area_spec_pt((-3.0, -0.001, 0.0), r_up, (0.0, 0.0, 0.0), (0.0, 1.0, 0.0), (1.0, 0.0, 0.0), 2.0, 1.2)
        p_neg = area_spec_pt((-3.0, +0.001, 0.0), r_up, (0.0, 0.0, 0.0), (0.0, 1.0, 0.0), (1.0, 0.0, 0.0), 2.0, 1.2)
        jump = math.sqrt(sum((p_pos[i] - p_neg[i])**2 for i in range(3)))
        self.assertLess(jump, 0.01, f'albAreaSpecPoint must not tear across planeDist==0 (jump={jump})')

        # H-3 & P0 Volumetric Cliff Fix: Capsule & Area use dual-scale analytical intervals + smooth single-sided fade
        self.assertIn('albRayCapsuleInterval(', vol_src)
        self.assertIn('albRaySphereInterval(', vol_src)
        self.assertIn('sideFade = smoothstep(-0.20, 0.25, sideDot);', vol_src)

        # M-2: Unit-length Lspec everywhere in alb_eval_pbr.glsl (zero division by clamped specDist)
        self.assertNotIn('vec3 Lspec = toSpec / specDist;', pbr_src)
        self.assertEqual(4, pbr_src.count('Lspec = toSpec / rawSpecDist;'))

        # L-3: evalPoints and evalCapsules short-circuit on ptCount > 0 / capCount > 0
        self.assertEqual(2, pbr_src.count('bool evalPoints = (ptCount > 0) &&'))
        self.assertEqual(2, pbr_src.count('bool evalCapsules = (capCount > 0) &&'))

        # M-5: PatcherScreen caches settings row count (zero per-frame buildSettingsRows allocation) and ellipsizes banners
        self.assertNotIn('buildSettingsRows().size()', screen_src)
        self.assertIn('int totalRows = cachedSettingsRowCount;', screen_src)
        self.assertIn('ellipsize(bridgeOnStr, maxBannerW)', screen_src)
        self.assertIn('ellipsize(handoffStr, maxBannerW)', screen_src)
        self.assertIn('ellipsize(subsysStr, maxBannerW)', screen_src)

    def test_apache2_license_and_maven_api_metadata(self):
        """Verifies Apache-2.0 LICENSE, attribution NOTICE.txt, pom.xml, and jitpack.yml."""
        with open(os.path.join(ROOT_DIR, 'LICENSE'), 'r', encoding='utf-8') as f:
            lic = f.read()
        with open(os.path.join(ROOT_DIR, 'NOTICE.txt'), 'r', encoding='utf-8') as f:
            notice = f.read()
        with open(os.path.join(ROOT_DIR, 'pom.xml'), 'r', encoding='utf-8') as f:
            pom = f.read()
        with open(os.path.join(ROOT_DIR, 'jitpack.yml'), 'r', encoding='utf-8') as f:
            jitpack = f.read()

        self.assertIn('Apache License', lic)
        self.assertIn('Version 2.0, January 2004', lic)
        self.assertIn('Copyright 2026 Aling7788565', lic)
        self.assertIn('Aling7788565', notice)
        self.assertIn('Apache License, Version 2.0', notice)
        self.assertIn('<artifactId>arcanelight-api</artifactId>', pom)
        self.assertIn('<version>1.2.0</version>', pom)
        self.assertIn('<maven.compiler.release>17</maven.compiler.release>', pom)
        self.assertIn('<maven.test.skip>true</maven.test.skip>', pom)
        self.assertIn('com/frierenflight/arcanelight/api/**/*.java', pom)
        self.assertIn('openjdk17', jitpack)

    def test_mod_logo_manifests_and_root_hygiene(self):
        """Verifies crisp 512x512 mod icon in resources, manifest logoFile wiring, and clean repo root."""
        res_logo = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'logo.png')
        root_logo = os.path.join(ROOT_DIR, 'logo.png')
        self.assertTrue(os.path.isfile(res_logo), 'Missing src/main/resources/logo.png')
        self.assertFalse(os.path.exists(root_logo), 'Stray root logo.png must be removed')

        for stale in (
            'arcanelight_bridge-neoforge-1.21.1-1.0.0.jar',
            'arcanelight_bridge-forge-1.20.1-1.0.0.jar',
        ):
            self.assertFalse(os.path.exists(os.path.join(ROOT_DIR, stale)), f'Stale root JAR remains: {stale}')

        with open(res_logo, 'rb') as f:
            raw = f.read()
        self.assertTrue(raw.startswith(b'\x89PNG\r\n\x1a\n'), 'src/main/resources/logo.png is not a valid PNG')
        self.assertEqual(b'IHDR', raw[12:16], 'PNG missing IHDR header chunk')
        width, height = struct.unpack('>II', raw[16:24])
        self.assertGreater(width, 0)
        self.assertGreater(height, 0)
        self.assertLessEqual(width, 512, f'logo.png width {width} exceeds 512')
        self.assertLessEqual(height, 512, f'logo.png height {height} exceeds 512')
        self.assertLess(len(raw), 400 * 1024, f'logo.png size {len(raw)} bytes exceeds 400 KB target')

        for toml_rel in (
            os.path.join('src', 'main', 'resources', 'META-INF', 'neoforge.mods.toml'),
            os.path.join('neoforge-1.21.4', 'src', 'main', 'resources', 'META-INF', 'neoforge.mods.toml'),
            os.path.join('forge', 'src', 'main', 'resources', 'META-INF', 'mods.toml'),
        ):
            with open(os.path.join(ROOT_DIR, toml_rel), 'r', encoding='utf-8') as f:
                toml_text = f.read()
            self.assertIn('logoFile="logo.png"', toml_text, f'{toml_rel} missing logoFile="logo.png"')

    def test_gitattributes_clean_pom_and_build_script_hygiene(self):
        """Verifies .gitattributes LF rules, clean pom.xml source-plugin includes, and build_multiloader.py hardening."""
        gitattr_path = os.path.join(ROOT_DIR, '.gitattributes')
        self.assertTrue(os.path.isfile(gitattr_path), 'Missing .gitattributes')
        with open(gitattr_path, 'r', encoding='utf-8') as f:
            gitattr = f.read()
        self.assertIn('* text=auto eol=lf', gitattr)
        for bin_rule in ('*.png binary', '*.jar binary', '*.zip binary'):
            self.assertIn(bin_rule, gitattr)

        with open(os.path.join(ROOT_DIR, 'pom.xml'), 'r', encoding='utf-8') as f:
            pom = f.read()
        src_plugin_m = re.search(
            r'<artifactId>maven-source-plugin</artifactId>.*?</plugin>', pom, re.S
        )
        self.assertIsNotNone(src_plugin_m, 'Missing maven-source-plugin block in pom.xml')
        src_plugin = src_plugin_m.group(0)
        self.assertIn('<include>com/frierenflight/arcanelight/api/**/*.java</include>', src_plugin)
        self.assertNotIn('META-INF/LICENSE', src_plugin)
        self.assertNotIn('META-INF/NOTICE.txt', src_plugin)

        with open(os.path.join(ROOT_DIR, 'build_multiloader.py'), 'r', encoding='utf-8') as f:
            bs = f.read()
        self.assertNotIn("'-source', '17', '-target', '17'", bs)
        self.assertIn("'--release', '17'", bs)
        self.assertIn("title='arcanelight-api'", bs)
        self.assertIn('os.path.relpath(jf, api_src_dir)', bs)
        self.assertIn("'logo.png' not in names", bs)
        self.assertIn('\'logoFile="logo.png"\' in mc_text', bs)

    def test_localization_percent_s_consistency_and_parity(self):
        """Verifies EN/TH exact 74-key parity, standardized %s format specifiers (0 %d), and splash assets."""
        lang_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'lang')
        with open(os.path.join(lang_dir, 'en_us.json'), 'r', encoding='utf-8') as f:
            en = json.load(f)
        with open(os.path.join(lang_dir, 'th_th.json'), 'r', encoding='utf-8') as f:
            th = json.load(f)

        self.assertEqual(74, len(en), f'Expected 74 keys in en_us.json, got {len(en)}')
        self.assertEqual(list(en.keys()), list(th.keys()), 'EN/TH key set or ordering mismatch')

        fmt_re = re.compile(r'%(?:\d+\$)?[sd%]')
        for k in en:
            ev, tv = en[k], th[k]
            self.assertTrue(isinstance(ev, str) and ev.strip(), f'Blank EN value for {k}')
            self.assertTrue(isinstance(tv, str) and tv.strip(), f'Blank TH value for {k}')
            self.assertNotIn('%d', ev, f'Legacy %d specifier remaining in en_us.json[{k}]')
            self.assertNotIn('%d', tv, f'Legacy %d specifier remaining in th_th.json[{k}]')
            self.assertEqual(fmt_re.findall(ev), fmt_re.findall(tv), f'Format specifier mismatch for {k}')

        for required_loading_key in (
            'gui.arcanelight_bridge.loading.title',
            'gui.arcanelight_bridge.loading.patching',
            'gui.arcanelight_bridge.loading.upgrading',
            'gui.arcanelight_bridge.loading.compiling',
            'gui.arcanelight_bridge.loading.reloading',
            'gui.arcanelight_bridge.loading.patch_detail',
            'gui.arcanelight_bridge.loading.please_wait',
            'gui.arcanelight_bridge.loading.compile_detail_1',
            'gui.arcanelight_bridge.loading.compile_detail_2',
            'gui.arcanelight_bridge.loading.footer_version',
            'gui.arcanelight_bridge.tip.direct_select',
        ):
            self.assertIn(required_loading_key, en, f'Missing key {required_loading_key} in en_us.json')
            self.assertIn(required_loading_key, th, f'Missing key {required_loading_key} in th_th.json')

        splash_path = os.path.join(
            ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'textures', 'gui', 'shader_loading_bg.png'
        )
        mcmeta_path = splash_path + '.mcmeta'
        self.assertTrue(os.path.isfile(splash_path), 'Missing full-screen shader_loading_bg.png')
        self.assertTrue(os.path.isfile(mcmeta_path), 'Missing shader_loading_bg.png.mcmeta')
        with open(splash_path, 'rb') as f:
            raw = f.read()
        self.assertEqual(raw[:8], b'\x89PNG\r\n\x1a\n', 'shader_loading_bg.png invalid PNG signature')
        w, h = struct.unpack('>II', raw[16:24])
        self.assertEqual((w, h), (1280, 720), f'Expected 1280x720 splash PNG, got {w}x{h}')
        self.assertLess(len(raw), 700 * 1024, f'shader_loading_bg.png too large ({len(raw)} bytes)')
        with open(mcmeta_path, 'r', encoding='utf-8') as f:
            mcmeta = json.load(f)
        self.assertTrue(mcmeta.get('texture', {}).get('blur'), 'splash .mcmeta must enable bilinear blur')
        self.assertTrue(mcmeta.get('texture', {}).get('clamp'), 'splash .mcmeta must enable edge clamp')

        self.assertIn('%s ticks, lights packed, Voxel %s', en['gui.arcanelight_bridge.probe.passed'])
        self.assertIn('%s ticks, Point+Beam+Spot+Ring packed, Voxel %s', en['gui.arcanelight_bridge.probe.passed_v2'])
        self.assertIn('%s ทิก, ส่งแสงสำเร็จ, Voxel %s', th['gui.arcanelight_bridge.probe.passed'])
        self.assertIn('%s ทิก, ส่ง Point+Beam+Spot+Ring สำเร็จ, Voxel %s', th['gui.arcanelight_bridge.probe.passed_v2'])
        self.assertIn('ที่แพตช์แล้ว', th['gui.arcanelight_bridge.probe.inactive'])
        self.assertNotIn('ที่รองรับ', th['gui.arcanelight_bridge.probe.inactive'])

    def test_closeup_capsule_and_area_volumetric_cliff_eliminated(self):
        """P0 regression test: Dual-scale Capsule & Area interval integration has zero close-up nearFade cliff."""
        glsl_dir = os.path.join(ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'glsl')
        with open(os.path.join(glsl_dir, 'alb_volumetric.glsl'), 'r', encoding='utf-8') as f:
            vol_src = f.read()

        # Verify Capsule & Area loops use analytical intervals + per-tap nearFade (not single-point cliff)
        eval_body = vol_src[vol_src.index('vec3 albEvaluateVolumetricScatterUv'):]
        self.assertNotIn('albRaySegmentClosest(', eval_body)
        self.assertIn('albRayCapsuleInterval(worldRayDir, maxRayDist, c0.xyz, c1.xyz, rWide)', eval_body)
        self.assertIn('albRayCapsuleInterval(worldRayDir, maxRayDist, c0.xyz, c1.xyz, rTight)', eval_body)
        self.assertIn('albRaySphereInterval(worldRayDir, maxRayDist, a0.xyz, rWide)', eval_body)
        self.assertIn('albRaySphereInterval(worldRayDir, maxRayDist, a0.xyz, rTight)', eval_body)

        def clamp(x, lo, hi):
            return max(lo, min(hi, x))

        def smoothstep(e0, e1, x):
            t = clamp((x - e0) / (e1 - e0), 0.0, 1.0)
            return t * t * (3.0 - 2.0 * t)

        def dot3(u, v):
            return u[0] * v[0] + u[1] * v[1] + u[2] * v[2]

        def sub3(u, v):
            return (u[0] - v[0], u[1] - v[1], u[2] - v[2])

        def add3(u, v):
            return (u[0] + v[0], u[1] + v[1], u[2] + v[2])

        def mul3(u, s):
            return (u[0] * s, u[1] * s, u[2] * s)

        def len3(u):
            return math.sqrt(dot3(u, u))

        def norm3(u):
            l = max(len3(u), 1e-12)
            return (u[0] / l, u[1] / l, u[2] / l)

        def ray_capsule_iv(ray_dir, max_ray_dist, a, b, radius):
            v = sub3(b, a)
            vv = dot3(v, v)
            if vv <= 1e-5:
                bs = dot3(a, ray_dir)
                cs = dot3(a, a) - radius * radius
                ds = bs * bs - cs
                if ds <= 0.0:
                    return (1.0, 0.0)
                sq = math.sqrt(ds)
                return (max(0.15, bs - sq), min(max_ray_dist, bs + sq))
            seg_len = math.sqrt(vv)
            axis = mul3(v, 1.0 / seg_len)
            d_par = dot3(ray_dir, axis)
            o_par = -dot3(a, axis)
            d_perp = sub3(ray_dir, mul3(axis, d_par))
            o_perp = sub3(mul3(a, -1.0), mul3(axis, o_par))
            a_q = dot3(d_perp, d_perp)
            b_q = dot3(d_perp, o_perp)
            c_q = dot3(o_perp, o_perp) - radius * radius
            s_lo, s_hi = 0.15, max_ray_dist
            if a_q > 1e-6:
                disc = b_q * b_q - a_q * c_q
                if disc <= 0.0:
                    return (1.0, 0.0)
                sq = math.sqrt(disc)
                if b_q >= 0.0:
                    q = -(b_q + sq)
                    r1 = q / a_q
                    r2 = (c_q / q) if abs(q) > 1e-6 else ((-b_q + sq) / a_q)
                else:
                    q = -(b_q - sq)
                    r2 = q / a_q
                    r1 = (c_q / q) if abs(q) > 1e-6 else ((-b_q - sq) / a_q)
                if r1 > r2:
                    r1, r2 = r2, r1
                s_lo = max(s_lo, r1)
                s_hi = min(s_hi, r2)
            elif c_q > 0.0:
                return (1.0, 0.0)
            if abs(d_par) > 1e-5:
                t0 = (-radius - o_par) / d_par
                t1 = (seg_len + radius - o_par) / d_par
                s_lo = max(s_lo, min(t0, t1))
                s_hi = min(s_hi, max(t0, t1))
            elif o_par < -radius or o_par > seg_len + radius:
                return (1.0, 0.0)
            return (s_lo, s_hi)

        def eval_capsule(ray_dir, max_ray_dist, a, b, max_r, core_r):
            r_wide = max_r * 0.90
            s_lo, s_hi = ray_capsule_iv(ray_dir, max_ray_dist, a, b, r_wide)
            seg_span = s_hi - s_lo
            if seg_span <= 0.02:
                return 0.0
            ab = sub3(b, a)
            ab_sq = dot3(ab, ab)
            tight_r = clamp(core_r * 2.2 + 0.6, 0.7, 3.2)
            wide_r = clamp(max_r * 0.24, 2.0, 7.5)
            r_tight = min(tight_r * 2.6, r_wide)
            w_acc = 0.0
            for i in range(4):
                s_tap = s_lo + seg_span * ((i + 0.5) * 0.25)
                tp = mul3(ray_dir, s_tap)
                u = clamp(dot3(sub3(tp, a), ab) / ab_sq, 0.0, 1.0) if ab_sq > 1e-5 else 0.0
                d = len3(sub3(tp, add3(a, mul3(ab, u))))
                if d >= r_wide:
                    continue
                w_acc += math.exp(-d / wide_r) * (1.0 - smoothstep(max_r * 0.18, r_wide, d)) * smoothstep(0.45, 2.0, s_tap)
            out = (w_acc * 0.25) * (seg_span / (seg_span + 2.0 * wide_r)) * 0.44
            t_lo, t_hi = ray_capsule_iv(ray_dir, max_ray_dist, a, b, r_tight)
            t_span = t_hi - t_lo
            if t_span > 0.02:
                t_acc = 0.0
                for i in range(4):
                    s_tap = t_lo + t_span * ((i + 0.5) * 0.25)
                    tp = mul3(ray_dir, s_tap)
                    u = clamp(dot3(sub3(tp, a), ab) / ab_sq, 0.0, 1.0) if ab_sq > 1e-5 else 0.0
                    d = len3(sub3(tp, add3(a, mul3(ab, u))))
                    if d >= r_tight:
                        continue
                    t_acc += (
                        math.exp(-(d * d) / max(tight_r * tight_r, 0.15))
                        * (1.0 - smoothstep(max_r * 0.18, r_wide, d))
                        * (1.0 - smoothstep(r_tight * 0.45, r_tight, d))
                        * smoothstep(0.45, 2.0, s_tap)
                    )
                out += (t_acc * 0.25) * (t_span / (t_span + 2.0 * tight_r)) * 0.80
            return out

        # 1. Exact close-up bug-report camera pose: horizontal & vertical 0.2-degree sweeps must have no step cliff
        a_cl, b_cl = (-1.6, 0.0, -14.0), (4.5, -0.3, 6.0)
        max_h_step = 0.0
        prev = None
        for deg10 in range(-600, 601, 2):
            rad = math.radians(deg10 / 10.0)
            val = eval_capsule(norm3((math.sin(rad), 0.05, -math.cos(rad))), 120.0, a_cl, b_cl, 20.0, 0.45)
            if prev is not None:
                max_h_step = max(max_h_step, abs(val - prev))
            prev = val
        self.assertLess(max_h_step, 0.008, f'Close-up horizontal sweep still has volumetric cliff: {max_h_step}')

        max_v_step = 0.0
        prev = None
        for deg10 in range(-450, 451, 2):
            rad = math.radians(deg10 / 10.0)
            val = eval_capsule(norm3((0.15, math.sin(rad), -math.cos(rad))), 120.0, a_cl, b_cl, 20.0, 0.45)
            if prev is not None:
                max_v_step = max(max_v_step, abs(val - prev))
            prev = val
        self.assertLess(max_v_step, 0.008, f'Close-up vertical sweep still has volumetric cliff: {max_v_step}')

        # 2. Far-view perpendicular brightness (z = -25) preserves lush atmospheric glow (~0.24..0.32 at center)
        far_center = eval_capsule((0.0, 0.0, -1.0), 200.0, (-12.0, 0.0, -25.0), (12.0, 0.0, -25.0), 20.0, 0.45)
        self.assertGreater(far_center, 0.22, f'Far-view capsule center too dim: {far_center}')
        self.assertLess(far_center, 0.36, f'Far-view capsule center too bright: {far_center}')

    def test_photon_rec2020_colorspace_spidereyes_guard_and_manifest_ordering(self):
        """P1/P2 + Manifest ordering regression: Photon converts Rec.709<->Rec.2020, skips spidereyes, manifests use ordering=NONE."""
        photon_path = os.path.join(
            ROOT_DIR, 'src', 'main', 'resources', 'assets', 'arcanelight_bridge', 'patches', 'photon.json'
        )
        with open(photon_path, 'r', encoding='utf-8') as f:
            photon = json.load(f)
        rules = {r['id']: r['snippet'] for r in photon['rules']}

        # P1: All 4 Photon injection rules convert ALB Linear Rec.709 output into Photon's Rec.2020 working space
        for rid in (
            'photon_deferred_pbr_inject',
            'photon_translucent_diffuse_inject',
            'photon_translucent_reflection_inject',
            'photon_composite_volumetric_inject',
        ):
            self.assertIn('rec709_to_working_color', rules[rid], f'{rid} must convert radiance to Rec.2020')

        for rid in ('photon_deferred_pbr_inject', 'photon_translucent_diffuse_inject'):
            self.assertIn('working_to_display_color', rules[rid], f'{rid} must convert material.albedo/f0 from Rec.2020 to Rec.709')

        # P2: Translucent hooks skip emissive PROGRAM_GBUFFERS_SPIDEREYES
        for rid in ('photon_translucent_diffuse_inject', 'photon_translucent_reflection_inject'):
            self.assertIn('#if !defined PROGRAM_GBUFFERS_SPIDEREYES', rules[rid], f'{rid} must guard PROGRAM_GBUFFERS_SPIDEREYES')

        # Bonus: Prevent NeoForge/Forge ModSorter CyclePresentException via ordering="NONE" on optional zoltraak_cinematic
        for toml_rel in (
            os.path.join('src', 'main', 'resources', 'META-INF', 'neoforge.mods.toml'),
            os.path.join('neoforge-1.21.4', 'src', 'main', 'resources', 'META-INF', 'neoforge.mods.toml'),
            os.path.join('forge', 'src', 'main', 'resources', 'META-INF', 'mods.toml'),
        ):
            with open(os.path.join(ROOT_DIR, toml_rel), 'r', encoding='utf-8') as f:
                toml_text = f.read()
            self.assertNotIn('ordering="AFTER"', toml_text, f'{toml_rel} must not use ordering="AFTER" (cycle risk)')
            self.assertIn('ordering="NONE"', toml_text)


if __name__ == '__main__':
    unittest.main()
