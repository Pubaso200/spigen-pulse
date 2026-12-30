# Contributing to Spigen Pulse

Thanks for helping improve Spigen Pulse! Bug reports, fixes, and documentation updates are welcome.

## Before you start
- Search existing issues first; open a new issue using the provided template.
- For security issues, follow [SECURITY.md](SECURITY.md) instead of opening a public issue.
- Keep changes focused and platform-safe (Linux, Windows, Android share the RCSP protocol).

## Development setup
```bash
git clone https://github.com/Pubaso200/spigen-pulse.git
cd spigen-pulse
python3 -m unittest discover -s tests -v
```

Optional tools:
- Python lint: `pip install ruff && ruff check .`
- Windows: `pip install -r requirements-windows.txt pyinstaller`
- Android: see [README.md](README.md#build--install--android-70--17)

## Pull requests
1. Fork the repo and create a branch from `main`.
2. Add or update tests for your change.
3. Run the full test suite and `ruff check .`.
4. Update `README.md` / `CHANGELOG.md` if behavior or versions change.
5. Open a PR using the template and describe what you tested.

## Versioning
Version numbers live in `rcsp.py`, `pyproject.toml`, `android/AndroidManifest.xml`, `android/src/dev/ryoku/spigenpulse/RcspCodec.java`, `packaging/` metadata, and `README.md`. `tests/test_release_metadata.py` checks they stay in sync.
