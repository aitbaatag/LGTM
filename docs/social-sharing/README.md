# Social Sharing

The existing Copy link button copies a full IPFS gateway URL. The bonus asks for a short URL.

- [ ] Create a short, stable local URL after successful publication. Store the mapping to the CID and language in persistent local storage. Handle key collisions and repeated requests.
- [ ] Resolve the URL using the configured gateway. Accept only known identifiers and prevent arbitrary redirects.
- [ ] Offer Copy short link alongside the original IPFS link. Open shared source as text and require an explicit Run action before executing it.
- [ ] Verify that a fresh browser can recover the same code and language after a backend restart. Test missing identifiers, unavailable storage and failed IPFS publication.

Coordinate the public application hostname and persistent volume with the infrastructure teammate.
