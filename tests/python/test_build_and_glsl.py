#!/usr/bin/env python3
"""
Python Unit Tests for Arcane Light Bridge Build Adaptation, GLSL Veil/SPIR-V Safety,
OpenGL/Vulkan Contract Parity, and Declarative Patch Recipes.

Copyright (c) 2026 Aling7788565. All Rights Reserved.
"""
import json
import os
import re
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


if __name__ == '__main__':
    unittest.main()
