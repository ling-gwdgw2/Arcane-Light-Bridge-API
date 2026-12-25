#!/usr/bin/env python3
"""
Python Unit Tests for Arcane Light Bridge Build Adaptation, GLSL Veil/SPIR-V Safety,
OpenGL/Vulkan Contract Parity, and Declarative Patch Recipes.

Copyright (c) 2026 Aling7788565. All Rights Reserved.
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
    def test_forge_source_adaptation(self):
        sample = (
            'import net.neoforged.neoforge.common.ModConfigSpec;\n'
            'public static final ModConfigSpec SPEC;\n'
            'ResourceLocation id = ResourceLocation.fromNamespaceAndPath("arcanelight_bridge", "dynamic/light_data");\n'
        )
        out = bm.adapt_common_source_for_forge(sample, 'Sample.java')
        self.assertIn('net.minecraftforge.common.ForgeConfigSpec', out)
        self.assertNotIn('ModConfigSpec', out)
        self.assertIn('new ResourceLocation("arcanelight_bridge", "dynamic/light_data")', out)
        self.assertNotIn('fromNamespaceAndPath', out)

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
            'albHasFeatureFlag', 'albFetchTileMask', 'albFetchVoxelToroidal', 'albFetchVoxel',
            'albSampleDepth', 'albLinearizeDepth', 'albProjectViewToScreen', 'albIsDepthOccluded',
        ):
            self.assertIn(sym, gl_src)
            self.assertIn(sym, vk_src)

        self.assertIn('texelFetch(albLightTex', gl_src)
        self.assertIn('#if __VERSION__ >= 130', gl_src)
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

        # 3. Test albHasFeatureFlag across full [0..31] range under exact, -1 ULP, and +1 ULP
        for flags in range(32):
            for bit in range(5):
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

    def test_forge_mods_toml_display_test_and_balanced_paren_adaptation(self):
        """Audits H-15, L-9 & L-11: Forge mods.toml displayTest + balanced-paren ResourceLocation adaptation."""
        forge_toml = os.path.join(ROOT_DIR, 'forge', 'src', 'main', 'resources', 'META-INF', 'mods.toml')
        with open(forge_toml, 'r', encoding='utf-8') as f:
            toml_text = f.read()
        self.assertIn('displayTest="IGNORE_ALL_VERSION"', toml_text,
                      'Forge 1.20.1 mods.toml must set displayTest="IGNORE_ALL_VERSION" for client-only multiplayer compat')
        for fam_name in ('Bliss', 'Complementary', 'BSL', 'Photon', 'Solas', 'MakeUp'):
            self.assertIn(fam_name, toml_text, f'Forge mods.toml description should mention {fam_name}')

        nested = 'ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(getNs("mod"), buildPath("dynamic", (1 + 2)));'
        adapted = bm.adapt_common_source_for_forge(nested, 'Nested.java')
        self.assertEqual(
            'ResourceLocation rl = new ResourceLocation(getNs("mod"), buildPath("dynamic", (1 + 2)));',
            adapted,
            'Balanced-paren adaptation must preserve nested parentheses inside fromNamespaceAndPath()',
        )


if __name__ == '__main__':
    unittest.main()
