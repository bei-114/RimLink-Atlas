"""Recheck a closed Atlas snapshot against its recorded in-game terrain definitions."""
from pathlib import Path
import argparse
import base64
import collections
import hashlib
import json
import struct
import sys
import xml.etree.ElementTree as ET
import zlib

integration = Path(__file__).resolve().parents[1] / "Integration"
sys.path.insert(0, str(integration))
import WorldMap


def require(condition, msg):
    if not condition:
        raise ValueError(msg)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def decode_floor(save, proof):
    maps = [m for m in ET.parse(save).findall(".//maps/li") if m.findtext("mapInfo/size") == "(250, 1, 250)"]
    require(len(maps) == 1, "Expected exactly one 250x250 map")
    raw = maps[0].findtext("terrainGrid/topGridDeflate", "")
    chunk = zlib.decompressobj(-15)
    data = chunk.decompress(base64.b64decode("".join(raw.split()), validate=True), 125001)
    require(len(data) == 125000 and chunk.eof and not chunk.unused_data, "Invalid raw terrain grid")
    # Short hashes depend on the active definitions. Never apply a saved palette to a different grid.
    require(sha(data) == proof["topGridDeflateDecodedSHA256"], "Different native grid. Use evidence for this exact save.")
    ids = struct.unpack("<62500H", data)
    defs = proof["nativeShortHashMapping"]
    require(set(map(str, ids)) == set(defs), "Incomplete terrain definitions")
    # MC rows run north to south. Verse indexes from the opposite edge.
    codes = "".join(defs[str(ids[250 * z + x])][1] for z in range(249, -1, -1) for x in range(250))
    require(len(codes) == 62500 and dict(collections.Counter(codes)) == proof["floorCategoryCounts"], "Unexpected category counts")
    require(sha(codes.encode("ascii")) == proof["nativeFloorSHA256"], "Native floor checksum differs")
    return codes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--save", type=Path, required=True)
    parser.add_argument("--world", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, default=integration / "Atlas/rc8-check.json")
    args = parser.parse_args()
    evidence = json.loads(args.evidence.read_text(encoding="utf8"))
    proof = evidence["native"]
    codes = decode_floor(args.save, proof)
    cells, stats = WorldMap.compare(args.save, args.world)
    require(stats in (evidence["after"], evidence["finalBuildReload"]) and not stats["mcCellsInUnreadChunks"], "Expected archived paired snapshot")
    require(codes == cells[::4], "Native grid and latest exchanged floors differ")
    require(codes == cells[2::4], "Native grid and MC floors differ")
    combined = "".join(cells[n:n+2] for n in range(0, len(cells), 4))
    require(sha(combined.encode("ascii")) == proof["reloadedFloorAndObjectsSHA256"], "In-game reload and exchange table differ")
    print("PASS 62500 native terrain codes, colony exchange table, reloaded categories and MC ground")


if __name__ == "__main__":
    main()
