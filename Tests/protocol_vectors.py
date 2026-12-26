"""Generate protocol cases without touching any actual game mailbox or save."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parent
CHANNEL = "isolated-protocol-test"
REQUEST_ID = "0123456789abcdef0123456789abcdef"


def request(item="wood", count="16", request_id=REQUEST_ID, channel=CHANNEL):
    return (
        '<RimLinkRequest version="1">'
        f"<id>{request_id}</id><channel>{channel}</channel>"
        f"<item>{item}</item><count>{count}</count>"
        "</RimLinkRequest>"
    )


def main():
    cases = [
        ("wood_16", request(), True, "wood", 16),
        ("iron_minimum", request("iron", "1"), True, "iron", 1),
        ("food_maximum", request("food", "256"), True, "food", 256),
        ("zero", request(count="0"), False, None, None),
        ("negative", request(count="-1"), False, None, None),
        ("too_many", request(count="257"), False, None, None),
        ("overflow", request(count="999999999999999999999999"), False, None, None),
        ("fraction", request(count="1.5"), False, None, None),
        ("unknown_item", request(item="unmapped"), False, None, None),
        ("path_id", request(request_id="../../outside"), False, None, None),
        ("uppercase_id", request(request_id=REQUEST_ID.upper()), False, None, None),
        ("wrong_channel", request(channel="different-channel"), False, None, None),
        ("path_channel", request(channel="../../outside"), False, None, None),
        ("unsupported_version", request().replace('version="1"', 'version="9"'), False, None, None),
        ("missing_count", request().replace("<count>16</count>", ""), False, None, None),
        ("wrong_root", request().replace("RimLinkRequest", "OtherRequest"), False, None, None),
        ("malformed", "<RimLinkRequest>", False, None, None),
        (
            "external_entity",
            '<!DOCTYPE RimLinkRequest [<!ENTITY x SYSTEM "file:///C:/never-read-this">]>'
            + request().replace("<item>wood</item>", "<item>&x;</item>"),
            False,
            None,
            None,
        ),
        ("oversized", request() + " " * (16 * 1024), False, None, None),
    ]
    destination = ROOT / "vectors"
    destination.mkdir(parents=True, exist_ok=True)
    manifest = []
    for name, xml, accepted, item, count in cases:
        path = destination / f"{name}.xml"
        payload = xml.encode("utf-8")
        path.write_bytes(payload)
        manifest.append(
            {
                "name": name,
                "file": path.name,
                "expected_valid": accepted,
                "expected_channel": CHANNEL,
                "expected_id": REQUEST_ID,
                "expected_item": item,
                "expected_count": count,
                "sha256": hashlib.sha256(payload).hexdigest(),
            }
        )
    (destination / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(f"Generated {len(manifest)} cases in {destination}")
    print("No game code has been executed or validated by this generator.")


if __name__ == "__main__":
    main()
