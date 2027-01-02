# Third-party material in this repository

ftbtv itself is [GPL-3.0](LICENSE). Libraries that are downloaded while building keep their own licences; the Windows
installer ships its notices in `licenses\` ([desktop/packaging](desktop/packaging)). These parts are in the repository:

| What | Where | Licence |
|---|---|---|
| [Mediabunny](https://github.com/Vanilagy/mediabunny) 1.66.8, unmodified apart from a note in the header | `server/app/static/web/mediabunny.js` | MPL-2.0, `mediabunny.LICENSE.txt` next to it |
| [Figtree](https://github.com/erikdkennedy/figtree), the font of the apps and the web app, unmodified | `android/core/ui/src/main/res/font`, `desktop/core/ui/src/main/resources/ftbtv/font`, `server/app/static/web` | OFL 1.1, `figtree.LICENSE.txt` ships with each |
| Common passwords from [SecLists](https://github.com/danielmiessler/SecLists), filtered | `server/app/auth/common_passwords.txt` | MIT, below |
| Film and show data and artwork from [TMDB](https://www.themoviedb.org) | test fixtures, `server/app/static/demo`, `docs/images` | belongs to its owners, shown as examples |

This product uses the TMDB API but is not endorsed or certified by TMDB.

## SecLists

```
MIT License

Copyright (c) 2018 Daniel Miessler

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
