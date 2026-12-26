"""SQLite 마스터 DB에서 안드로이드 앱 내장용 assets/seed_stores.json을 생성하는 CLI."""

from __future__ import annotations

import argparse
from pathlib import Path

from pipeline.builder import write_seed_json
from pipeline.store_db import CultureStoreDB, DEFAULT_DB_FILENAME


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="안드로이드 앱 내장용 seed_stores.json 생성")
    parser.add_argument(
        "--db",
        type=Path,
        default=Path("/data/history") / DEFAULT_DB_FILENAME,
        help="SQLite 마스터 DB 경로",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("../app/src/main/assets/seed_stores.json"),
        help="출력 seed_stores.json 경로",
    )
    args = parser.parse_args(argv)
    db = CultureStoreDB(args.db)
    stores = db.get_all_active_normalized_stores()
    write_seed_json(stores, args.output)
    print(f"생성 완료: {args.output} ({len(stores)}건)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
