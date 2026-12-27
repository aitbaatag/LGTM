# Performance Profiling

The existing duration chart measures elapsed time. This bonus requires CPU usage, memory allocations and hot paths associated with traces.

- [ ] Part 1 should identify the profiled process and execution phase. Distinguish the Java service, compiler and Wasmtime child processes.
- [ ] Correlate samples with the trace and time window. Keep source code and user output out of profile labels.
- [ ] Infrastructure should configure local profile collection, storage and trace-to-profile navigation in Grafana.
- [ ] Together, demonstrate CPU-heavy and allocation-heavy examples, inspect hot functions and check concurrent runs for incorrect attribution. Document sampling limitations for very short runs.
