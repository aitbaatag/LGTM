import { cpp } from "@codemirror/lang-cpp";
import { go } from "@codemirror/lang-go";
import { java } from "@codemirror/lang-java";
import { python } from "@codemirror/lang-python";
import { rust } from "@codemirror/lang-rust";
import { EXAMPLE_SOURCE } from "./example";

export const languages = [
  {
    id: "rust",
    name: "Rust",
    file: "main.rs",
    syntax: rust,
    runtime: "WebAssembly",
    source: EXAMPLE_SOURCE,
  },
  {
    id: "c",
    name: "C",
    file: "main.c",
    syntax: cpp,
    runtime: "WebAssembly",
    source: `#include <stdio.h>

int main(void) {
    int samples[] = {142, 3, 12, 23};
    int total = 0;

    for (int i = 0; i < 4; i++) {
        total += samples[i];
        printf("Event %d: %d ms\\n", i + 1, samples[i]);
    }

    printf("Total: %d ms\\n", total);
    return 0;
}
`,
  },
  {
    id: "go",
    name: "Go",
    file: "main.go",
    syntax: go,
    runtime: "WebAssembly",
    source: `package main

import "fmt"

func main() {
    samples := []int{142, 3, 12, 23}
    total := 0

    for i, ms := range samples {
        total += ms
        fmt.Printf("Event %d: %d ms\\n", i+1, ms)
    }

    fmt.Printf("Total: %d ms\\n", total)
}
`,
  },
  {
    id: "java",
    name: "Java 17",
    file: "Main.java",
    syntax: java,
    runtime: "OpenJDK 17",
    source: `public class Main {
    record Event(String name, int millis) {}

    public static void main(String[] args) {
        var events = new Event[] {
            new Event("Trace", 142),
            new Event("Log", 3),
            new Event("Metric", 12)
        };

        int total = 0;
        for (var event : events) {
            System.out.println(event.name() + ": " + event.millis() + " ms");
            total += event.millis();
        }
        System.out.println("Total: " + total + " ms");
    }
}
`,
  },
  {
    id: "python",
    name: "Python",
    file: "main.py",
    syntax: python,
    runtime: "CPython 3.11",
    source: `events = {"Trace": 142, "Log": 3, "Metric": 12}

for name, millis in events.items():
    print(f"{name}: {millis} ms")

slowest = max(events, key=events.get)
print(f"Slowest: {slowest} took {events[slowest]} ms")
`,
  },
];
