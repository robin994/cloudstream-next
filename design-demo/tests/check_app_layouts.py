#!/usr/bin/env python3
"""Validate the restyle's XML and preserve original ViewBinding contracts."""
import argparse
import re
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "app/src/main/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"
BASE = "e8331f5d"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True)


def changed_resources():
    tracked = git("diff", "--name-only", BASE, "--", "app/src/main/res").splitlines()
    untracked = git("ls-files", "--others", "--exclude-standard", "app/src/main/res").splitlines()
    return sorted(set(tracked + untracked))


def by_id(root, name):
    return next(node for node in root.iter() if node.get(ANDROID + "id", "").split("/")[-1] == name)


def layout(name):
    return ET.parse(RES / "layout" / (name + ".xml")).getroot()


class LayoutChecks(unittest.TestCase):
    def test_existing_binding_ids_and_types(self):
        for path in changed_resources():
            if not path.endswith(".xml"):
                continue
            with self.subTest(path=path):
                current = ET.parse(ROOT / path).getroot()
                if "/layout/" not in path:
                    continue
                original = ET.fromstring(git("show", f"{BASE}:{path}"))
                def bindings(tree):
                    return Counter((node.get(ANDROID + "id"), node.tag) for node in tree.iter()
                                   if node.get(ANDROID + "id"))
                before, after = bindings(original), bindings(current)
                self.assertFalse(before - after, "Original IDs and widget types must remain")
                allowed = {("@id/next_top_bar", "com.lagradost.cloudstream3.ui.next.NextNavigationBar"), ("@+id/next_search_status", "TextView")}
                self.assertTrue(set(after - before).issubset(allowed))

    def test_search_overlay_below_header(self):
        phone = layout("fragment_search")
        tv = layout("fragment_search_tv")
        for tree in (phone, tv):
            overlay = by_id(tree, "search_suggestions_recycler")
            history = by_id(tree, "search_history_recycler")
            parent = next(node for node in tree.iter() if overlay in list(node))
            self.assertEqual(parent.tag, "FrameLayout")
            self.assertIs(list(parent)[-1], overlay)
            self.assertIn(history, list(parent))
            self.assertIsNone(overlay.get(ANDROID + "layout_marginTop"))
            self.assertFalse(any(node.get(ANDROID + "id", "").endswith("/next_search_scope") for node in tree.iter()))
            classic_filter = by_id(tree, "search_filter")
            self.assertEqual(classic_filter.get(ANDROID + "focusable"), "true")
            self.assertEqual(by_id(tree, "main_search").get(ANDROID + "nextFocusRight"), "@id/search_filter")
            self.assertEqual(classic_filter.get(ANDROID + "nextFocusLeft"), "@id/main_search")
        columns = list(tv)[0]
        self.assertEqual(columns.get(ANDROID + "orientation"), "horizontal")
        left, right = list(columns)
        self.assertIn(by_id(tv, "main_search"), list(left.iter()))
        self.assertIn(by_id(tv, "search_history_recycler"), list(left.iter()))
        for name in ("search_master_recycler", "search_autofit_results"):
            self.assertIn(by_id(tv, name), list(right.iter()))

    def test_no_stale_phone_bookmark_focus_target(self):
        phone = layout("fragment_result")
        for node in phone.iter():
            for attribute, value in node.attrib.items():
                if attribute.startswith(ANDROID + "nextFocus"):
                    self.assertNotIn(value, {"@id/result_bookmark_button", "@id/result_bookmark_Button"})
        tv = layout("fragment_result_tv")
        self.assertIsNotNone(by_id(tv, "result_bookmark_Button"))
        for node in tv.iter():
            for attribute, value in node.attrib.items():
                if attribute.startswith(ANDROID + "nextFocus"):
                    self.assertNotEqual(value, "@id/result_bookmark_button")

    def test_xml_and_compose_dark_palette_match(self):
        colors = {node.get("name"): node.text.strip().upper()
                  for node in ET.parse(RES / "values/colors.xml").getroot()
                  if node.tag == "color" and node.text}
        palette = (ROOT / "shared/src/commonMain/kotlin/com/lagradost/cloudstream4/theme/Palette.kt").read_text()
        for xml, kotlin in {
            "colorPrimary": "Primary",
            "colorPrimaryDark": "PrimaryDark",
            "primaryGrayBackground": "DarkPrimaryGrayBg",
            "primaryBlackBackground": "DarkBlackBg",
            "iconGrayBackground": "DarkIconGrayBg",
            "boxItemBackground": "DarkBoxItemBg",
            "textColor": "DarkText",
            "grayTextColor": "DarkGrayText",
        }.items():
            with self.subTest(color=xml):
                match = re.search(r"val " + kotlin + r" = Color\(0xFF([0-9A-Fa-f]{6})\)", palette)
                self.assertIsNotNone(match)
                self.assertEqual(colors[xml], "#" + match.group(1).upper())

    def test_top_navigation_and_action_strip(self):
        for name in ("activity_main", "activity_main_tv"):
            screen = layout(name)
            self.assertEqual(by_id(screen, "nav_rail_view").get(ANDROID + "visibility"), "gone")
            self.assertEqual(by_id(screen, "nav_view").get(ANDROID + "visibility"), "gone")
            self.assertEqual(by_id(screen, "nav_host_fragment").get(APP + "layout_constraintTop_toBottomOf"), "@id/next_top_bar")
            self.assertEqual(by_id(screen, "nav_host_fragment").get(APP + "layout_constraintStart_toStartOf"), "parent")
        tree = layout("fragment_result_tv")
        actions = by_id(tree, "result_play_parent")
        parent = next(node for node in tree.iter() if actions in list(node))
        self.assertEqual(parent.tag, "HorizontalScrollView")


def compile_resources(aapt2):
    with tempfile.TemporaryDirectory(prefix="next-resource-check-") as out:
        for path in changed_resources():
            if not path.endswith(".xml"):
                continue
            subprocess.run([aapt2, "compile", "-o", out, str(ROOT / path)], check=True)
    print("AAPT2: changed Android XML resources compiled successfully.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--aapt2", help="Optional path to SDK aapt2 for resource compilation")
    args = parser.parse_args()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(LayoutChecks)
    if not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful():
        raise SystemExit(1)
    if args.aapt2:
        compile_resources(args.aapt2)
