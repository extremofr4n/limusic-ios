"""Generate local files for a CarPlay provisioning profile already approved by Apple."""

from pathlib import Path
import plistlib

project = Path(__file__).resolve().parent
output = project / ".carplay"

if __name__ == "__main__":
    with (project / "Limusic/Info.plist").open("rb") as source:
        metadata = plistlib.load(source)
    with (project / "Limusic.entitlements").open("rb") as source:
        entitlements = plistlib.load(source)
    manifest = metadata.setdefault("UIApplicationSceneManifest", {})
    configurations = manifest.setdefault("UISceneConfigurations", {})
    configurations["CPTemplateApplicationSceneSessionRoleApplication"] = [{
        "UISceneConfigurationName": "Limusic CarPlay",
        "UISceneClassName": "CPTemplateApplicationScene",
        "UISceneDelegateClassName": "$(PRODUCT_MODULE_NAME).CarPlaySceneDelegate",
    }]
    entitlements["com.apple.developer.carplay-audio"] = True
    output.mkdir(exist_ok=True)
    for name, value in (("Info.plist", metadata), ("Limusic.entitlements", entitlements)):
        (output / name).write_bytes(plistlib.dumps(value))
