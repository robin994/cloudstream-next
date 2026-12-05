#!/usr/bin/env python3
"""Guard the upstream Android feature surface during the Next visual milestone.

These are static contract tests, not device or playback tests. Upstream's
original Android feature code and extension SDK must remain available, and the
navigation/manifest wiring must continue to point to real app components.
"""
import subprocess
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BASE = 'e8331f5d'
ANDROID = '{http://schemas.android.com/apk/res/android}'
APP = '{http://schemas.android.com/apk/res-auto}'
APP_ROOT = 'app/src/main/'


def git(*args):
    return subprocess.check_output(['git', *args], cwd=ROOT, text=True)


def upstream(path):
    return ET.fromstring(git('show', f'{BASE}:{path}'))


def current(path):
    return ET.parse(ROOT / path).getroot()


def route_contract(tree):
    # Include the argument and action graph; a visual change must not remove
    # any original destination, deep-link or action argument.
    for node in tree.iter():
        if node.text is not None and not node.text.strip():
            node.text = None
        if node.tail is not None and not node.tail.strip():
            node.tail = None
    return ET.tostring(tree, encoding='unicode')


class FullAppContract(unittest.TestCase):
    def test_upstream_android_and_sdk_sources_preserved(self):
        files = git('ls-tree', '-r', '--name-only', BASE, APP_ROOT + 'java', 'library/src').splitlines()
        missing = [path for path in files if not (ROOT / path).is_file()]
        self.assertEqual(missing, [], 'Upstream Android or SDK source files removed')
        # The first milestone must not change the existing extension SDK ABI.
        self.assertEqual(git('diff', '--name-only', BASE, '--', 'library/src').strip(), '')

    def test_original_navigation_graph_preserved(self):
        files = git('ls-tree', '-r', '--name-only', BASE, APP_ROOT + 'res/navigation').splitlines()
        self.assertTrue(files)
        for path in files:
            with self.subTest(path=path):
                tree = current(path)
                if path.endswith('/mobile_navigation.xml'):
                    for destination, fragment in [('navigation_discover', 'DiscoverFragment'), ('navigation_catalog_detail', 'CatalogDetailFragment')]:
                        added = [node for node in tree if node.get(ANDROID + 'id') == '@+id/' + destination]
                        self.assertEqual(len(added), 1)
                        self.assertEqual(added[0].get(ANDROID + 'name'), 'com.lagradost.cloudstream3.ui.catalog.' + fragment)
                        tree.remove(added[0])
                    live = [node for node in tree if node.get(ANDROID + 'id') == '@+id/navigation_live_tv']
                    self.assertEqual(len(live), 1)
                    self.assertEqual(live[0].get(ANDROID + 'name'), 'com.lagradost.cloudstream3.ui.livetv.LiveTvFragment')
                    tree.remove(live[0])
                    tv_settings = [node for node in tree if node.get(ANDROID + 'id') == '@+id/navigation_settings_tv']
                    self.assertEqual(len(tv_settings), 1)
                    self.assertEqual(tv_settings[0].get(ANDROID + 'name'), 'com.lagradost.cloudstream3.ui.livetv.LiveTvSettingsFragment')
                    tree.remove(tv_settings[0])
                    tv_settings_action = [node for node in tree if node.get(ANDROID + 'id') == '@+id/action_navigation_global_to_navigation_settings_tv']
                    self.assertEqual(len(tv_settings_action), 1)
                    self.assertEqual(tv_settings_action[0].get(APP + 'destination'), '@id/navigation_settings_tv')
                    tree.remove(tv_settings_action[0])
                    # Only the main Library renderer changes. The upstream implementation remains explicitly reachable.
                    library = next(node for node in tree if node.get(ANDROID+'id') == '@+id/navigation_library')
                    self.assertEqual(library.get(ANDROID+'name'), 'com.lagradost.cloudstream3.ui.catalog.NextLibraryFragment')
                    legacy = next(node for node in tree if node.get(ANDROID+'id') == '@+id/navigation_library_legacy')
                    self.assertEqual(legacy.get(ANDROID+'name'), 'com.lagradost.cloudstream3.ui.library.LibraryFragment')
                    tree.remove(legacy)
                    library.set(ANDROID+'name', 'com.lagradost.cloudstream3.ui.library.LibraryFragment')
                    nav = (ROOT / APP_ROOT / 'java/com/lagradost/cloudstream3/ui/next/NextNavigationBar.kt').read_text()
                    self.assertNotIn('Triple(R.id.next_nav_downloads', nav)
                self.assertEqual(route_contract(tree), route_contract(upstream(path)))

    def test_primary_destinations_are_real_fragments(self):
        menu = current(APP_ROOT + 'res/menu/bottom_nav_menu.xml')
        graph = current(APP_ROOT + 'res/navigation/mobile_navigation.xml')
        destinations = {node.get(ANDROID + 'id'): node.get(ANDROID + 'name')
                        for node in graph.iter('fragment')}
        wanted = {'navigation_home': 'ui.home.HomeFragment',
                  'navigation_search': 'ui.search.SearchFragment',
                  'navigation_library': 'ui.catalog.NextLibraryFragment',
                  'navigation_downloads': 'ui.download.DownloadFragment',
                  'navigation_settings': 'ui.settings.SettingsFragment2'}
        self.assertEqual({node.get(ANDROID + 'id').split('/')[-1] for node in menu.iter('item')}, set(wanted))
        for name, suffix in wanted.items():
            self.assertEqual(destinations['@+id/' + name], 'com.lagradost.cloudstream3.' + suffix)

    def test_original_application_components_preserved(self):
        path = APP_ROOT + 'AndroidManifest.xml'
        def contract(tree):
            return {(node.tag, node.get(ANDROID + 'name'), ET.tostring(node, encoding='unicode'))
                    for node in tree.iter()
                    if node.tag in {'activity', 'activity-alias', 'service', 'receiver', 'provider', 'uses-permission'}}
        self.assertFalse(contract(upstream(path)) - contract(current(path)))

    def test_build_uses_real_app_and_sdk_361(self):
        catalog = (ROOT / 'gradle/libs.versions.toml').read_text()
        self.assertIn('compileSdk = "36"', catalog)
        self.assertIn('compileSdkMinor = "1"', catalog)
        self.assertIn('targetSdk = "36"', catalog)
        self.assertIn('minSdk = "23"', catalog)
        build = (ROOT / 'app/build.gradle.kts').read_text()
        self.assertIn('implementation(project(":library"))', build)
        self.assertIn('implementation(project(":shared"))', build)
        self.assertNotIn('design-demo', build)
        self.assertFalse(list((ROOT / '.github/workflows').glob('*.yml')))
        self.assertFalse(list((ROOT / '.github/workflows').glob('*.yaml')))


if __name__ == '__main__':
    unittest.main(verbosity=2)
