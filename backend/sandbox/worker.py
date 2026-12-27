"""Single-job, offline worker. Only the Spring API mounts the other end of this socket."""
import os
from pathlib import Path
import selectors
import shutil
import signal
import socket
import struct
import subprocess
import tempfile
import time
import traceback

GUARD = '/usr/local/bin/guard'
WASM = ['/usr/local/bin/wasmtime', 'run', '-C', 'cache=n', '-W', 'timeout=5s',
        '-W', 'max-memory-size=10485760', 'main.wasm']
FILES = {'c': 'main.c', 'go': 'main.go', 'java': 'Main.java', 'python': 'main.py'}
BUILD = {
    'c': ['/usr/bin/clang-14', '--target=wasm32-wasi', '--sysroot=/usr', '-fuse-ld=/usr/bin/wasm-ld-14',
          '-O1', 'main.c', '-o', 'main.wasm'],
    'go': ['/usr/local/go/bin/go', 'build', '-p=2', '-ldflags=-s -w', '-o', 'main.wasm', 'main.go'],
    'java': ['/opt/java17/bin/javac', '-J-XX:-UsePerfData', '-J-Xmx128m', '-proc:none',
             '--release', '17', '-encoding', 'UTF-8', 'Main.java'],
    'python': ['/usr/bin/python3', '-IBS', '-c', "compile(open('main.py','rb').read(),'main.py','exec')"],
}
NATIVE = {
    'java': ['/opt/java17/bin/java', '-Xint', '-Xmx32m', '-Xms8m', '-XX:+UseSerialGC',
             '-XX:-UsePerfData', '-XX:ActiveProcessorCount=1', '-XX:MaxMetaspaceSize=64m',
             '-XX:CompressedClassSpaceSize=32m', '-XX:MaxDirectMemorySize=10m',
             '-XX:-UseContainerSupport', '-Dfile.encoding=UTF-8', '-cp', '.', 'Main'],
    'python': ['/usr/bin/python3', '-IBS', 'main.py'],
}


def invoke(command, directory, env, seconds, cap):
    streams = [bytearray(), bytearray()]
    deadline = time.monotonic() + seconds
    proc = subprocess.Popen(command, cwd=directory, env=env, stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, start_new_session=True)
    status = 'SUCCESS'
    try:
        with selectors.DefaultSelector() as sel:
            sel.register(proc.stdout, selectors.EVENT_READ, streams[0])
            sel.register(proc.stderr, selectors.EVENT_READ, streams[1])
            remaining = cap
            while sel.get_map():
                events = sel.select(max(0, deadline - time.monotonic()))
                if not events or time.monotonic() >= deadline:
                    raise subprocess.TimeoutExpired(command[0], seconds)
                for key, _ in events:
                    chunk = os.read(key.fd, 4096)
                    if not chunk:
                        sel.unregister(key.fd)
                        continue
                    key.data.extend(chunk[:remaining])
                    remaining -= len(chunk)
                    if remaining < 0:
                        raise OverflowError
            code = proc.wait(timeout=max(0, deadline-time.monotonic()))
            if code:
                status = 'RUNTIME_ERROR'
                if b'wasm trap: interrupt' in streams[1]:
                    status = 'TIMEOUT'
                elif any(x in streams[1] for x in (b'MemoryError', b'OutOfMemoryError', b'out of memory')):
                    status = 'MEMORY_LIMIT'
    except subprocess.TimeoutExpired:
        status = 'TIMEOUT'
        streams[1] = b'Time limit reached.'
    except OverflowError:
        status = 'OUTPUT_LIMIT'
    finally:
        if proc.poll() is None:
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        proc.wait()
        proc.stdout.close()
        proc.stderr.close()
    return status, bytes(streams[0]), bytes(streams[1])


def reply(conn, start, status, out, err):
    elapsed = round((time.monotonic() - start) * 1000)
    conn.sendall(struct.pack('>H', len(status)) + status.encode() +
                 struct.pack('>II', elapsed, len(out)) + out + struct.pack('>I', len(err)) + err)


def handle(conn):
    conn.settimeout(10)
    with conn.makefile('rb') as data, tempfile.TemporaryDirectory() as directory:
        size, = struct.unpack('>H', data.read(2))
        if size > 8:
            return
        lang = data.read(size).decode('ascii')
        length, = struct.unpack('>I', data.read(4))
        if lang not in FILES or not 0 < length <= 65536:
            return
        source = data.read(length)
        if len(source) != length:
            return
        start = time.monotonic()
        work = Path(directory)
        (work / FILES[lang]).write_bytes(source)
        env = {'PATH': '/usr/bin', 'TMPDIR': directory, 'HOME': directory, 'LANG': 'C.UTF-8'}
        if lang == 'go':
            shutil.copytree('/opt/go-cache', work / 'cache')
            env.update(GOOS='wasip1', GOARCH='wasm', GOCACHE=str(work/'cache'), GO111MODULE='off',
                       GOMAXPROCS='2', GOPROXY='off', GOTOOLCHAIN='local', CGO_ENABLED='0')
        status, out, err = invoke([GUARD, 'compile', lang, *BUILD[lang]], work, env, 18, 16384)
        if status != 'SUCCESS':
            reply(conn, start, 'COMPILE_ERROR', b'', err or out or b'Compiler stopped.')
            return
        reply(conn, start, status, b'', b'')
        if data.read(1) != b'\x01':
            return
        start = time.monotonic()
        command = [GUARD, 'run', lang, *NATIVE[lang]] if lang in NATIVE else WASM
        reply(conn, start, *invoke(command, work, {'LANG': 'C.UTF-8'}, 5, 10240))


if __name__ == '__main__':
    path = Path('/worker/run.sock')
    path.unlink(missing_ok=True)
    with socket.socket(socket.AF_UNIX) as server:
        server.bind(str(path))
        path.chmod(0o600)
        server.listen(1)
        while True:
            client, _ = server.accept()
            with client:
                try:
                    handle(client)
                except Exception:
                    traceback.print_exc()
