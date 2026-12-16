#!/usr/bin/env python3
"""
Glory VPN deterministic patcher for official 2dust/v2rayNG source tree.
- Injects Glory VPN dark-mode Login Gate, Cloudflare API checker, MMKV auto-import bridge,
  and Minimalist Dashboard wrapping V2RayServiceManager.
- Rebrands app_name, applicationId, and copies Glory VPN adaptive/legacy launcher icons.
- Moves MAIN/LAUNCHER intent filter to GloryLoginActivity so users cannot bypass subscription verification.
- Configures ABI splits to output arm64-v8a, armeabi-v7a, and universal APKs cleanly.
"""

import os
import re
import shutil
import sys
from pathlib import Path


def patch_manifest(manifest_path: Path) -> None:
    xml = manifest_path.read_text(encoding="utf-8")

    # Remove MAIN/LAUNCHER intent-filter from original MainActivity so GloryLoginActivity is sole launcher
    launcher_pattern = re.compile(
        r"<intent-filter>\s*"
        r"<action\s+android:name=\"android\.intent\.action\.MAIN\"\s*/>\s*"
        r"<category\s+android:name=\"android\.intent\.category\.LAUNCHER\"\s*/>\s*"
        r"</intent-filter>",
        re.DOTALL,
    )
    xml = launcher_pattern.sub("", xml)

    # Remove any previous Glory entries if re-running idempotently
    xml = re.sub(r"<!-- GLORY_VPN_ACTIVITIES_START -->.*?<!-- GLORY_VPN_ACTIVITIES_END -->", "", xml, flags=re.DOTALL)

    glory_activities = """
        <!-- GLORY_VPN_ACTIVITIES_START -->
        <activity
            android:name="com.v2ray.ang.glory.GloryLoginActivity"
            android:exported="true"
            android:label="@string/app_name"
            android:theme="@style/Theme.AppCompat.NoActionBar"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <activity
            android:name="com.v2ray.ang.glory.GloryDashboardActivity"
            android:exported="false"
            android:label="@string/app_name"
            android:theme="@style/Theme.AppCompat.NoActionBar" />
        <!-- GLORY_VPN_ACTIVITIES_END -->
    """

    if "</application>" not in xml:
        raise RuntimeError(f"Missing </application> tag in {manifest_path}")

    xml = xml.replace("</application>", f"{glory_activities}\n    </application>", 1)
    manifest_path.write_text(xml, encoding="utf-8")
    print(f"[GloryPatch] Patched AndroidManifest.xml -> GloryLoginActivity set as LAUNCHER")


def patch_strings(res_dir: Path) -> None:
    for strings_file in res_dir.glob("values*/strings.xml"):
        content = strings_file.read_text(encoding="utf-8")
        updated = re.sub(
            r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
            r"\1Glory VPN\2",
            content,
            flags=re.DOTALL,
        )
        if updated != content:
            strings_file.write_text(updated, encoding="utf-8")
    print("[GloryPatch] Updated app_name to 'Glory VPN' across resource locales")


def copy_icons(repo_root: Path, v2ray_res_dir: Path) -> None:
    src_res = repo_root / "app" / "src" / "main" / "res"
    if not src_res.exists():
        print("[GloryPatch] Source res dir not found; skipping icon copy")
        return

    # Copy foreground art drawable
    icon_art = src_res / "drawable" / "ic_glory_icon_art.png"
    if icon_art.exists():
        dst_drawable = v2ray_res_dir / "drawable"
        dst_drawable.mkdir(parents=True, exist_ok=True)
        shutil.copy2(icon_art, dst_drawable / "ic_glory_icon_art.png")

        for xml_name in ("ic_launcher_foreground.xml", "ic_launcher_background.xml"):
            src_xml = src_res / "drawable" / xml_name
            if src_xml.exists():
                shutil.copy2(src_xml, dst_drawable / xml_name)

    # Copy adaptive icon XMLs
    src_anydpi = src_res / "mipmap-anydpi-v26"
    dst_anydpi = v2ray_res_dir / "mipmap-anydpi-v26"
    if src_anydpi.exists():
        dst_anydpi.mkdir(parents=True, exist_ok=True)
        for f in src_anydpi.glob("*.xml"):
            shutil.copy2(f, dst_anydpi / f.name)

    # Copy mipmap PNGs across all densities and remove conflicting webp/png defaults
    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        src_mip = src_res / f"mipmap-{density}"
        dst_mip = v2ray_res_dir / f"mipmap-{density}"
        if src_mip.exists():
            dst_mip.mkdir(parents=True, exist_ok=True)
            for old in dst_mip.glob("ic_launcher*.webp"):
                old.unlink()
            for png in src_mip.glob("ic_launcher*.png"):
                shutil.copy2(png, dst_mip / png.name)

    print("[GloryPatch] Copied Glory VPN launcher icons into v2rayNG resources")


def patch_gradle(app_dir: Path) -> None:
    gradle_kts = app_dir / "build.gradle.kts"
    gradle_groovy = app_dir / "build.gradle"
    target = gradle_kts if gradle_kts.exists() else gradle_groovy
    if not target.exists():
        raise RuntimeError(f"No build.gradle(.kts) found in {app_dir}")

    text = target.read_text(encoding="utf-8")

    # Rebrand applicationId cleanly while preserving namespace (com.v2ray.ang)
    text = re.sub(
        r'applicationId\s*=?\s*"com\.v2ray\.ang"',
        'applicationId = "com.gloryvpn.client"' if target.suffix == ".kts" else 'applicationId "com.gloryvpn.client"',
        text,
    )

    # Ensure splits.abi builds arm64-v8a, armeabi-v7a, and universal APKs
    if "splits" in text and "abi" in text:
        text = re.sub(
            r'include\([^)]*\)',
            'include("arm64-v8a", "armeabi-v7a")',
            text,
            count=1,
        )
        text = re.sub(r'isUniversalApk\s*=\s*false', 'isUniversalApk = true', text)
        text = re.sub(r'universalApk\s+false', 'universalApk true', text)

    target.write_text(text, encoding="utf-8")
    print(f"[GloryPatch] Patched {target.name} (applicationId=com.gloryvpn.client, ABI splits enabled)")


def copy_glory_sources(repo_root: Path, v2ray_app_dir: Path) -> None:
    kotlin_root = v2ray_app_dir / "src" / "main" / "kotlin"
    if not kotlin_root.exists():
        kotlin_root = v2ray_app_dir / "src" / "main" / "java"

    dst_pkg = kotlin_root / "com" / "v2ray" / "ang" / "glory"
    dst_pkg.mkdir(parents=True, exist_ok=True)

    src_dir = repo_root / "v2rayng-patch" / "src"
    for kt_file in sorted(src_dir.glob("*.kt")):
        shutil.copy2(kt_file, dst_pkg / kt_file.name)
        print(f"[GloryPatch] Injected {kt_file.name} -> {dst_pkg}")


def main() -> None:
    if len(sys.argv) < 3:
        print("Usage: apply_glory_patch.py <repo_root> <v2rayng_root>")
        sys.exit(1)

    repo_root = Path(sys.argv[1]).resolve()
    v2ray_root = Path(sys.argv[2]).resolve()
    v2ray_app_dir = v2ray_root / "V2rayNG" / "app"
    if not v2ray_app_dir.exists():
        v2ray_app_dir = v2ray_root / "app"
    if not v2ray_app_dir.exists():
        raise RuntimeError(f"Could not locate v2rayNG app directory under {v2ray_root}")

    copy_glory_sources(repo_root, v2ray_app_dir)
    copy_icons(repo_root, v2ray_app_dir / "src" / "main" / "res")
    patch_strings(v2ray_app_dir / "src" / "main" / "res")
    patch_manifest(v2ray_app_dir / "src" / "main" / "AndroidManifest.xml")
    patch_gradle(v2ray_app_dir)
    print("[GloryPatch] Glory VPN patch applied successfully!")


if __name__ == "__main__":
    main()
