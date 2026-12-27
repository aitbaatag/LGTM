"""Run inside the offline worker to check compilers and isolation without publishing."""
import socket
import struct

def check(lang, source, expected='SUCCESS', output='42'):
    with socket.socket(socket.AF_UNIX) as conn:
        conn.settimeout(30)
        conn.connect('/worker/run.sock')
        data = conn.makefile('rb')
        def number(size=4):
            return int.from_bytes(data.read(size), 'big')
        def phase():
            status = data.read(number(2)).decode()
            ms = number()
            out = data.read(number()).decode(errors='replace')
            err = data.read(number()).decode(errors='replace')
            print(lang, status, ms, out[:120], err[:450], flush=True)
            return status, out
        src = source.encode()
        conn.sendall(struct.pack('>H',len(lang))+lang.encode()+struct.pack('>I',len(src))+src)
        status, out = phase()
        if status == 'SUCCESS':
            conn.sendall(bytes([1]))
            status, out = phase()
        return status == expected and (status != 'SUCCESS' or out.strip() == output)

tests = [
    ('c', '#include <stdio.h>\nint main(void){puts("42");}'),
    ('go', 'package main\nimport "fmt"\nfunc main(){fmt.Println(42)}'),
    ('java', 'public class Main { public static void main(String[] args){System.out.println(42);} }'),
    ('python', 'print(42)'),
]
tests.extend((lang, 'invalid syntax !!!', 'COMPILE_ERROR') for lang in ('c', 'go', 'java', 'python'))
tests.extend([
    ('python', 'print("x" * 12000)', 'OUTPUT_LIMIT'),
    ('python', 'while True: pass', 'TIMEOUT'),
    ('python', 'a = bytearray(100000000)', 'MEMORY_LIMIT'),
    ('python', 'open("new-file", "w")', 'RUNTIME_ERROR'),
    ('python', 'import socket; socket.socket()', 'RUNTIME_ERROR'),
    ('java', 'class Main { public static void main(String[] args) throws Exception { new java.net.ServerSocket(0); }}', 'RUNTIME_ERROR'),
    ('java', 'class Main { public static void main(String[] args) throws Exception { new java.io.FileOutputStream("new-file"); }}', 'RUNTIME_ERROR'),
    ('java', 'class Main { public static void main(String[] args) { byte[] a = new byte[100000000]; }}', 'MEMORY_LIMIT'),
])
if not all([check(*test) for test in tests]):
    raise SystemExit(1)
