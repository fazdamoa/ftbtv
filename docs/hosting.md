# Where to run it

Video doesn't pass through the server, so it doesn't need to be fast. It needs a 64-bit processor (Intel/AMD or ARM), about 2 GB
of memory, 10 GB of disk, and to be on all the time.

## At home

An old PC, a NAS that runs Docker, a mini PC, or a Raspberry Pi 4 or 5 with a 64-bit system. For use at home you need
nothing else. From outside, a [Cloudflare tunnel](cloudflare.md#tunnel) works without opening a port in your router.

## In the cloud

| | What you get | Good to know |
|---|---|---|
| [Oracle Cloud Always Free](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm) | ARM machine, up to 2 cores and 12 GB of memory, free with no end date | Often sold out in busy regions. Oracle may take back machines it considers idle. Choose the `VM.Standard.A1.Flex` shape: the free AMD ones only have 1 GB |
| [AWS Free Tier](https://aws.amazon.com/free/) | $100 to $200 of credit for new accounts | Lasts 6 months at most, then the free account closes. Choose a type with 2 GB, like `t4g.small` or `t3.small` |
| [Hetzner Cloud](https://www.hetzner.com/cloud/) | 2 cores and 4 GB (CX23, or CAX11 with ARM) for roughly €6 a month | Not free, but no surprises. The cheap ones are in Europe |

Looked up in December 2026; check the provider's page, because these change. Google Cloud's free machine has 1 GB of memory, which is
too little.

Any other provider works too. Take Ubuntu or Debian,
[install Docker](https://docs.docker.com/engine/install/), and follow the [quick start](../README.md#quick-start).

A cloud server needs a domain with HTTPS: see [Cloudflare](cloudflare.md) or [Reverse proxy](reverse-proxy.md).

**Firewall:** open only what your way in needs. A tunnel needs nothing, the others need port 443 (a reverse proxy also 80). Use
the provider's own firewall ("security group", "security list"): Docker's ports go around `ufw`. On Oracle, the machine has a
firewall of its own as well, which has to let the port in.
