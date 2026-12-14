# Embedded Linux DuckDB Spatial dependency notices

These notices accompany DuckDB Spatial v1.5.6 for linux_amd64, with
extension SHA-256
bcaa2dd6b967b20985bf34aef3f9f1c04621d81546580cf6ee897c388bdd67c0.
The Spatial source revision is 04270fe7bb4eb412765cce8afde0276a9d81d3ba.
The executable contains locally defined library functions for all seven
components below.

| Component | Source and notice |
| --- | --- |
| GDAL 3.8.5 | Upstream source license inventory at release commit 1d418c1. [Notice](https://github.com/OSGeo/gdal/blob/1d418c1c1a1655c9f0afc944d6c928a60a7ad99a/LICENSE.TXT) |
| PROJ 9.1.1 | Upstream source license at release commit f314e72. The package carries separate notices for the embedded CRS registries. [Notice](https://github.com/OSGeo/PROJ/blob/f314e720a9e5a61f653d21e07e720038370a6e16/COPYING) |
| SQLite 3.49.1 | The public-domain notice comes from Spatial's SQLite overlay. The compiled sqlite3_sourceid() matches the release source ID. [Overlay](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/sqlite3/portfile.cmake) · [SQLite release](https://sqlite.org/releaselog/3_49_1.html) · [Public-domain terms](https://sqlite.org/copyright.html) |
| Expat 2.6.4 | XML_ExpatVersion() identifies this release. The notice comes from commit 2691aff. The exact CI port selection remains open. [Notice](https://github.com/libexpat/libexpat/blob/2691aff4304a6d7e053199c205620136481b9dd1/expat/COPYING) |
| curl 8.17.0 | The official curl-8_17_0 tag at commit 400fffa declares 8.17.0-DEV, as reported by the binary. This directory also includes the ISC notices from the tagged curl source. [Version](https://github.com/curl/curl/blob/400fffa90f30c7a2dc762fa33009d24851bd2016/include/curl/curlver.h) · [Notice](https://github.com/curl/curl/blob/400fffa90f30c7a2dc762fa33009d24851bd2016/COPYING) |
| OpenSSL 3.6.0 | Upstream license at release commit 7b371d8. [License](https://github.com/openssl/openssl/blob/7b371d80d959ec9ab4139d09d78e83c090de9779/LICENSE.txt) |
| zlib 1.3.1 | Upstream license at release commit 51b7f2a. [License](https://github.com/madler/zlib/blob/51b7f2abdade71cd9bb0e7a373ef2610ec6f9daf/LICENSE) |

The vcpkg recipes identify the source archives and their patches. The
extension's effective build and cache records, the complete set of linked
dependencies and their notices, and its rebuild and relinking materials
still need review.
