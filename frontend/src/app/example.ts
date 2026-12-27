/** Shown when the playground opens. Small, but touches the things Rust is known for. */
export const EXAMPLE_SOURCE = `// Rust, compiled to WebAssembly and run in a sandbox.
// Edit anything, then press Run.

use std::collections::HashMap;
use std::fmt;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum Signal {
    Log,
    Metric,
    Trace,
}

struct Event {
    signal: Signal,
    millis: u32,
}

impl fmt::Display for Event {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        write!(f, "{:?} took {} ms", self.signal, self.millis)
    }
}

fn slowest(events: &[Event]) -> Option<&Event> {
    events.iter().max_by_key(|e| e.millis)
}

fn main() {
    let events = vec![
        Event { signal: Signal::Trace, millis: 142 },
        Event { signal: Signal::Log, millis: 3 },
        Event { signal: Signal::Metric, millis: 12 },
        Event { signal: Signal::Trace, millis: 23 },
    ];

    // Group and sum with iterators and a HashMap.
    let mut totals: HashMap<Signal, u32> = HashMap::new();
    for e in &events {
        *totals.entry(e.signal).or_insert(0) += e.millis;
    }

    let mut rows: Vec<_> = totals.into_iter().collect();
    rows.sort_by(|a, b| b.1.cmp(&a.1));
    for (signal, total) in rows {
        println!("{:<7}{:>5} ms  {}", format!("{:?}", signal), total, "#".repeat((total / 10) as usize));
    }

    // Option + pattern matching instead of null.
    match slowest(&events) {
        Some(e) => println!("\\nSlowest: {}", e),
        None => println!("\\nNo events"),
    }
}
`;
