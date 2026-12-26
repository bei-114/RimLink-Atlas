"""Host the installed game's own CLR. Never starts a game or loads a save."""
import ctypes
import os
import pathlib
import struct
import sys

GAME = pathlib.Path(os.environ.get('RIMWORLD_GAME_PATH', r'C:\Program Files (x86)\Steam\steamapps\common\RimWorld'))
HERE = pathlib.Path(__file__).resolve().parent
MOD = HERE.parent / 'Assemblies' / 'MinecraftRimLink.dll'
VECTORS = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else HERE.parent.parent / 'Tests' / 'vectors'

def managed(path):
    try:
        with path.open('rb') as stream:
            stream.seek(0x3c)
            pe = struct.unpack('<I', stream.read(4))[0]
            stream.seek(pe + 24)
            magic = struct.unpack('<H', stream.read(2))[0]
            stream.seek(pe + 24 + (112 if magic == 0x20b else 96) + 14 * 8)
            return struct.unpack('<II', stream.read(8))[0] != 0
    except (OSError, struct.error):
        return False

os.add_dll_directory(str(GAME))
core = ctypes.WinDLL(str(GAME / 'coreclr.dll'))
init = core.coreclr_initialize
init.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int, ctypes.POINTER(ctypes.c_char_p), ctypes.POINTER(ctypes.c_char_p), ctypes.POINTER(ctypes.c_void_p), ctypes.POINTER(ctypes.c_uint)]
init.restype = ctypes.c_int
execute = core.coreclr_execute_assembly
execute.argtypes = [ctypes.c_void_p, ctypes.c_uint, ctypes.c_int, ctypes.POINTER(ctypes.c_char_p), ctypes.c_char_p, ctypes.POINTER(ctypes.c_uint)]
execute.restype = ctypes.c_int
tpa = ';'.join(str(path) for path in GAME.glob('*.dll') if managed(path)) + ';' + str(MOD)
keys = (ctypes.c_char_p * 3)(b'TRUSTED_PLATFORM_ASSEMBLIES', b'APP_PATHS', b'APP_CONTEXT_BASE_DIRECTORY')
values = (ctypes.c_char_p * 3)(tpa.encode(), (str(GAME) + ';' + str(HERE) + ';' + str(MOD.parent)).encode(), str(HERE).encode())
handle = ctypes.c_void_p()
domain = ctypes.c_uint()
result = init(str(HERE / 'TestLoad.dll').encode(), b'RimLinkIsolatedClrTest', 3, keys, values, ctypes.byref(handle), ctypes.byref(domain))
print('coreclr_initialize=' + hex(result & 0xffffffff), flush=True)
if result < 0:
    sys.exit(1)
args = (ctypes.c_char_p * 2)(str(MOD).encode(), str(VECTORS).encode())
code = ctypes.c_uint()
result = execute(handle, domain, 2, args, str(HERE / 'TestLoad.dll').encode(), ctypes.byref(code))
print('coreclr_execute_assembly=' + hex(result & 0xffffffff) + ' managed_exit=' + str(code.value), flush=True)
sys.exit(1 if result < 0 else code.value)
