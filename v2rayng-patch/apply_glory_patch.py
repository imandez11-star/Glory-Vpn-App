#!/usr/bin/env python3
"""
Glory VPN deterministic patcher for official 2dust/v2rayNG source tree.
- Injects Glory VPN dark-mode Login Gate, Cloudflare API checker, MMKV auto-import bridge,
  and Minimalist Dashboard wrapping LauncherManager / CoreServiceManager.
- Rebrands app_name, applicationId, and installs Glory VPN adaptive/legacy launcher icons
  with collision-free drawable names so AAPT2 never encounters duplicate resources.
- Moves MAIN/LAUNCHER intent filter to GloryLoginActivity so users cannot bypass subscription verification.
"""

import re
import shutil
import sys
from pathlib import Path


def patch_manifest(manifest_path: Path) -> None:
    xml = manifest_path.read_text(encoding="utf-8")

    # Remove MAIN/LAUNCHER & MAIN/LEANBACK_LAUNCHER intent-filters from original activities
    launcher_pattern = re.compile(
        r"<intent-filter>\s*"
        r"<action\s+android:name=\"android\.intent\.action\.MAIN\"\s*/>\s*"
        r"<category\s+android:name=\"android\.intent\.category\.(?:LAUNCHER|LEANBACK_LAUNCHER)\"\s*/>\s*"
        r"</intent-filter>",
        re.DOTALL,
    )
    xml = launcher_pattern.sub("", xml)

    # Remove any previous Glory entries if re-running idempotently
    xml = re.sub(
        r"<!-- GLORY_VPN_ACTIVITIES_START -->.*?<!-- GLORY_VPN_ACTIVITIES_END -->",
        "",
        xml,
        flags=re.DOTALL,
    )

    glory_activities = """
        <!-- GLORY_VPN_ACTIVITIES_START -->
        <activity
            android:name="com.v2ray.ang.glory.GloryLoginActivity"
            android:exported="true"
            android:label="@string/app_name"
            android:theme="@style/AppThemeDayNight.NoActionBar"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>
        <activity
            android:name="com.v2ray.ang.glory.GloryDashboardActivity"
            android:exported="false"
            android:launchMode="singleTask"
            android:label="@string/app_name"
            android:theme="@style/AppThemeDayNight.NoActionBar" />
        <!-- GLORY_VPN_ACTIVITIES_END -->
    """

    if "</application>" not in xml:
        raise RuntimeError(f"Missing </application> tag in {manifest_path}")

    xml = xml.replace("</application>", f"{glory_activities}\n    </application>", 1)
    manifest_path.write_text(xml, encoding="utf-8")
    print("[GloryPatch] Patched AndroidManifest.xml -> GloryLoginActivity set as sole LAUNCHER")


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

    shortcuts_xml = res_dir / "xml" / "shortcuts.xml"
    if shortcuts_xml.exists():
        sc = shortcuts_xml.read_text(encoding="utf-8")
        sc = sc.replace('android:targetPackage="com.v2ray.ang"', 'android:targetPackage="com.gloryvpn.client"')
        shortcuts_xml.write_text(sc, encoding="utf-8")

    print("[GloryPatch] Updated app_name to 'Glory VPN' across resource locales")


def copy_icons(repo_root: Path, v2ray_res_dir: Path) -> None:
    src_res = repo_root / "app" / "src" / "main" / "res"
    if not src_res.exists():
        print("[GloryPatch] Source res dir not found; skipping icon copy")
        return

    icon_art = src_res / "drawable" / "ic_glory_icon_art.png"
    if icon_art.exists():
        dst_drawable = v2ray_res_dir / "drawable"
        dst_drawable.mkdir(parents=True, exist_ok=True)
        shutil.copy2(icon_art, dst_drawable / "glory_icon_art.png")

        # Use collision-free drawable names so we don't clash with v2rayNG's values/ic_launcher_background.xml
        (dst_drawable / "glory_launcher_bg.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
            '    <solid android:color="#060A13" />\n'
            '</shape>\n',
            encoding="utf-8",
        )
        (dst_drawable / "glory_launcher_fg.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<layer-list xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <item android:width="66dp" android:height="66dp" '
            'android:drawable="@drawable/glory_icon_art" android:gravity="center" />\n'
            '</layer-list>\n',
            encoding="utf-8",
        )

        dst_anydpi = v2ray_res_dir / "mipmap-anydpi-v26"
        dst_anydpi.mkdir(parents=True, exist_ok=True)
        adaptive_xml = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@drawable/glory_launcher_bg" />\n'
            '    <foreground android:drawable="@drawable/glory_launcher_fg" />\n'
            '</adaptive-icon>\n'
        )
        (dst_anydpi / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
        (dst_anydpi / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")

    # Replace legacy raster launcher icons across all densities
    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        src_mip = src_res / f"mipmap-{density}"
        dst_mip = v2ray_res_dir / f"mipmap-{density}"
        if src_mip.exists():
            dst_mip.mkdir(parents=True, exist_ok=True)
            for old in dst_mip.glob("ic_launcher*.webp"):
                old.unlink()
            for png in src_mip.glob("ic_launcher*.png"):
                shutil.copy2(png, dst_mip / png.name)

    print("[GloryPatch] Installed Glory VPN adaptive & legacy launcher icons cleanly")


def patch_gradle(app_dir: Path) -> None:
    gradle_kts = app_dir / "build.gradle.kts"
    gradle_groovy = app_dir / "build.gradle"
    target = gradle_kts if gradle_kts.exists() else gradle_groovy
    if not target.exists():
        raise RuntimeError(f"No build.gradle(.kts) found in {app_dir}")

    text = target.read_text(encoding="utf-8")

    # Rebrand applicationId cleanly while preserving namespace (com.v2ray.ang) and v2rayNG's existing ABI splits
    text = re.sub(
        r'applicationId\s*=\s*"com\.v2ray\.ang"',
        'applicationId = "com.gloryvpn.client"',
        text,
    )
    text = re.sub(
        r'applicationId\s+"com\.v2ray\.ang"',
        'applicationId "com.gloryvpn.client"',
        text,
    )

    target.write_text(text, encoding="utf-8")
    print(f"[GloryPatch] Patched {target.name} (applicationId=com.gloryvpn.client; preserved native ABI splits)")


def copy_glory_sources(repo_root: Path, v2ray_app_dir: Path) -> None:
    kotlin_root = v2ray_app_dir / "src" / "main" / "java"
    if not (kotlin_root / "com" / "v2ray" / "ang").exists():
        kotlin_root = v2ray_app_dir / "src" / "main" / "kotlin"

    dst_pkg = kotlin_root / "com" / "v2ray" / "ang" / "glory"
    dst_pkg.mkdir(parents=True, exist_ok=True)

    src_dir = repo_root / "v2rayng-patch" / "src"
    for kt_file in sorted(src_dir.glob("*.kt")):
        shutil.copy2(kt_file, dst_pkg / kt_file.name)
        print(f"[GloryPatch] Injected {kt_file.name} -> {dst_pkg}")


def patch_notification_target(v2ray_app_dir: Path) -> None:
    nm_path = (
        v2ray_app_dir / "src" / "main" / "java" / "com" / "v2ray" / "ang" / "handler" / "NotificationManager.kt"
    )
    if not nm_path.exists():
        print("[GloryPatch] NotificationManager.kt not found; skipping notification target patch")
        return

    src = nm_path.read_text(encoding="utf-8")
    target = "Intent(service, MainActivity::class.java)"
    replacement = "Intent(service, com.v2ray.ang.glory.GloryDashboardActivity::class.java)"
    if target in src:
        src = src.replace(target, replacement)
        nm_path.write_text(src, encoding="utf-8")
        print("[GloryPatch] Patched NotificationManager.kt -> VPN notification opens GloryDashboardActivity")
    else:
        print("[GloryPatch] NotificationManager.kt already patched or pattern unchanged")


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
    patch_notification_target(v2ray_app_dir)
    patch_gradle(v2ray_app_dir)
    print("[GloryPatch] Glory VPN patch applied successfully!")


if __name__ == "__main__":
    main()
