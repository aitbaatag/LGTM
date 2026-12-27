# Deep IPFS Integration

The current ipfs.upload span measures the local Kubo request. It cannot establish when the content becomes retrievable by another peer.

- [ ] Part 1 should propagate trace context into Kubo requests and correlate the resulting CID with the execution trace. Check which headers Kubo actually accepts.
- [ ] Infrastructure should enable Kubo trace export and configure the collector and trace viewer.
- [ ] Together, verify that a trace links to real Kubo operations. Measure elapsed time from publication to the first successful retrieval of both files by a fresh peer. Record the observation network, retry interval and timeout.
- [ ] Demonstrate success and timeout separately. A local peer test proves local transfer only. A provider announcement does not prove public retrieval.

The [existing verifier](../../scripts/check-ipfs.sh) can check file integrity during development. A single peer measures availability at that peer, not worldwide propagation.
