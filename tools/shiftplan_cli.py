#!/usr/bin/env python3
"""
ShiftPlan CLI Hub — единое интерактивное меню для всех утилит проекта.

Работает на Linux, macOS, Windows и Termux (только стандартная библиотека Python 3).
Запуск:
    python3 tools/shiftplan_cli.py
Дополнительные флаги:
    --status      Показать состояние проекта (версия, ключи, инструменты)
    --list        Показать все утилиты с кратким описанием
    --info <id>   Подробное описание конкретной утилиты
"""

from __future__ import annotations

import argparse
import getpass
import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, List, Optional, Tuple

UUID_RE = re.compile(
    r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)
DEFAULT_WORKER_URL = "https://shiftplan.az19602012.workers.dev"


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def read_gradle_version(root: Path) -> Tuple[str, str]:
    gradle = root / "app" / "build.gradle.kts"
    if not gradle.is_file():
        return "?", "?"
    text = gradle.read_text(encoding="utf-8")
    code = re.search(r"versionCode\s*=\s*(\d+)", text)
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    return (name.group(1) if name else "?", code.group(1) if code else "?")


def is_public_key_set(root: Path) -> bool:
    trust = root / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateTrust.kt"
    if not trust.is_file():
        return False
    text = trust.read_text(encoding="utf-8")
    m = re.search(r'const val PUBLIC_KEY_SPKI_BASE64:\s*String\s*=\s*"([^"]*)"', text)
    return bool(m and m.group(1).strip())


def clear_screen() -> None:
    if sys.stdout.isatty():
        print("\033[2J\033[H", end="")


def ask(prompt: str, default: str = "") -> str:
    suffix = f" [{default}]" if default else ""
    try:
        val = input(f"{prompt}{suffix}: ").strip()
    except EOFError:
        return default
    return val if val else default


def ask_yes_no(prompt: str, default: bool = False) -> bool:
    hint = "Y/n" if default else "y/N"
    val = ask(f"{prompt} ({hint})").lower()
    if not val:
        return default
    return val in ("y", "yes", "д", "да")


def ask_uuid(prompt: str, env_fallback: str = "") -> Optional[str]:
    preset = os.environ.get(env_fallback, "").strip() if env_fallback else ""
    val = ask(prompt, default=preset)
    if not val:
        print("Отменено: UUID не указан.")
        return None
    if not UUID_RE.match(val):
        print(f"Ошибка: «{val}» не похоже на UUID (формат xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx).")
        return None
    return val.lower()


def ask_uuid_list(prompt: str) -> Optional[str]:
    preset = os.environ.get("SHIFTPLAN_TEST_DEVICE_UUID", "").strip()
    val = ask(prompt, default=preset)
    if not val:
        print("Отменено: UUID не указан.")
        return None
    parts = [p.strip().lower() for p in val.split(",") if p.strip()]
    bad = [p for p in parts if not UUID_RE.match(p)]
    if not parts or bad:
        print(f"Ошибка: неверный UUID: {', '.join(bad) if bad else 'пустой список'}")
        return None
    return ",".join(parts)


def format_cmd(cmd: List[str]) -> str:
    def q(s: str) -> str:
        return f'"{s}"' if (" " in s or "\t" in s or not s) else s

    return " ".join(q(c) for c in cmd)


def run_tool(
    cmd: List[str],
    root: Path,
    extra_env: Optional[dict] = None,
    confirm_label: str = "Запустить эту команду?",
    default_confirm: bool = True,
) -> int:
    print("\nБудет выполнена команда:")
    print(f"  {format_cmd(cmd)}")
    if not ask_yes_no(confirm_label, default=default_confirm):
        print("Отменено.")
        return 0
    env = os.environ.copy()
    if extra_env:
        env.update(extra_env)
    print("\n" + "─" * 60)
    try:
        res = subprocess.run(cmd, cwd=str(root), env=env, shell=False)
        code = res.returncode
    except KeyboardInterrupt:
        print("\nПрервано пользователем.")
        code = 130
    except FileNotFoundError as exc:
        print(f"Не найдена программа: {exc}")
        code = 127
    print("─" * 60)
    if code == 0:
        print("Готово (код выхода: 0).")
    else:
        print(f"Завершено с кодом: {code}.")
    return code


def ensure_worker_env(need_admin: bool = True) -> Optional[dict]:
    env: dict = {}
    url = os.environ.get("SHIFTPLAN_WORKER_URL", "").strip()
    if not url:
        url = ask("URL Cloudflare Worker", DEFAULT_WORKER_URL)
    if not url.startswith("https://"):
        print("Ошибка: URL Worker должен начинаться с https://")
        return None
    env["SHIFTPLAN_WORKER_URL"] = url.rstrip("/")

    if need_admin:
        token = os.environ.get("SHIFTPLAN_ADMIN_TOKEN", "").strip()
        if not token:
            print("Введите SHIFTPLAN_ADMIN_TOKEN (ввод скрыт, нигде не сохраняется).")
            token = getpass.getpass("ADMIN_TOKEN: ").strip()
        if not token:
            print("Отменено: токен не введён.")
            return None
        env["SHIFTPLAN_ADMIN_TOKEN"] = token
    return env


def py(root: Path, script: str, *args: str) -> List[str]:
    return [sys.executable, str(root / "tools" / script), *args]


# ─────────────────────────── Действия утилит ───────────────────────────


def action_build_local(root: Path) -> None:
    build_type = ask("Тип сборки (release / debug)", "release").lower()
    if build_type not in ("release", "debug"):
        print("Ошибка: выберите release или debug.")
        return
    cmd = py(root, "publish_release.py", "--dry-run", "--build-type", build_type)
    if ask_yes_no("Повысить versionCode/versionName автоматически?", default=False):
        cmd.append("--bump")
    if build_type == "debug" and not (root / "release-signing/update_private_key.pem").is_file():
        cmd.append("--allow-unsigned")
    run_tool(cmd, root)


def action_release_targeted(root: Path) -> None:
    uuids = ask_uuid_list("UUID телефона(ов) через запятую (из Настройки → Обновления)")
    if not uuids:
        return
    cmd = py(root, "publish_release.py", "--target-device", uuids)
    if ask_yes_no("Повысить versionCode/versionName автоматически?", default=True):
        cmd.append("--bump")
    note = ask("Короткое описание изменений (Enter — ввести позже)")
    if note:
        cmd.extend(["--changelog-ru", note, "--changelog-uk", note, "--changelog-en", note])
    run_tool(cmd, root)


def action_promote_release(root: Path) -> None:
    ver_name, _ = read_gradle_version(root)
    tag = ask("Тег релиза на GitHub (например v1.0.8)", f"v{ver_name}" if ver_name != "?" else "")
    if not tag:
        print("Отменено: тег не указан.")
        return
    run_tool(
        py(root, "publish_release.py", "--promote", tag),
        root,
        confirm_label=f"Открыть релиз {tag} для ВСЕХ устройств?",
        default_confirm=False,
    )


def action_release_all(root: Path) -> None:
    cmd = py(root, "publish_release.py")
    if ask_yes_no("Повысить versionCode/versionName автоматически?", default=True):
        cmd.append("--bump")
    note = ask("Короткое описание изменений (Enter — ввести позже)")
    if note:
        cmd.extend(["--changelog-ru", note, "--changelog-uk", note, "--changelog-en", note])
    run_tool(
        cmd,
        root,
        confirm_label="Опубликовать релиз на GitHub ДЛЯ ВСЕХ устройств?",
        default_confirm=False,
    )


def action_verify_updates(root: Path) -> None:
    print("Режимы проверки:")
    print("  1. Офлайн (патчи, код безопасности, локальная проверка)")
    print("  2. Онлайн (плюс проверка манифеста на GitHub)")
    print("  3. Глубокая (скачать APK/патчи с GitHub и сверить SHA-256)")
    print("  4. Локальный файл release_assets/update-manifest.json")
    mode = ask("Выбери режим", "1")
    cmd = py(root, "verify_update_system.py")
    if mode == "1":
        cmd.append("--offline")
    elif mode == "3":
        cmd.append("--deep-verify")
    elif mode == "4":
        manifest = ask("Путь к manifest.json", "release_assets/update-manifest.json")
        cmd.extend(["--manifest", manifest, "--offline"])
    if mode in ("1", "2", "3") and ask_yes_no("Запустить проверку на подключённом ADB-телефоне?", default=False):
        cmd.append("--launch-check")
    run_tool(cmd, root)


def action_send_test_update(root: Path) -> None:
    mode = ask("Что отправить (both / notification / popup)", "both").lower()
    if mode not in ("both", "notification", "popup"):
        print("Ошибка: допустимы both, notification, popup.")
        return
    ver = ask("Тестовая версия", "1.0.99")
    notes = ask("Текст изменений (Enter — стандартный)")
    cmd = py(root, "send_test_update.py", "--mode", mode, "--version-name", ver)
    if notes:
        cmd.extend(["--notes", notes])
    run_tool(cmd, root)


def action_publish_content(root: Path) -> None:
    cmd = py(root, "publish_content.py")
    dry = ask_yes_no("Сначала тестовый режим (dry-run, без заливки на GitHub)?", default=True)
    if dry:
        cmd.append("--dry-run")
    ann = ask("Объявление (Enter — не менять)")
    if ann:
        cmd.extend(["--announcement", ann])
    elif ask_yes_no("Очистить текущее объявление?", default=False):
        cmd.append("--clear-announcement")
    hol = ask("Добавить праздник YYYY-MM-DD:CZECH|UKRAINIAN|CHURCH:Название (Enter — пропустить)")
    if hol:
        cmd.extend(["--add-holiday", hol])
    uah = ask("Курс UAH за 1 CZK (Enter — не менять)")
    if uah:
        cmd.extend(["--uah", uah])
    run_tool(cmd, root)


def action_generate_keys(root: Path) -> None:
    print("ВНИМАНИЕ: пересоздание ключей ломает доверие к обновлениям на уже установленных телефонах!")
    if (root / "release-signing/update_private_key.pem").is_file():
        print("Приватный ключ уже существует: release-signing/update_private_key.pem")
        if not ask_yes_no("Всё равно перезаписать ключ (--force)?", default=False):
            return
        run_tool(py(root, "generate_update_keys.py", "--force"), root, default_confirm=False)
    else:
        run_tool(py(root, "generate_update_keys.py"), root, default_confirm=False)


def action_devices(root: Path) -> None:
    print("Способ подключения:")
    print("  1. Через Wrangler D1 (без ADMIN_TOKEN, использует вход wrangler)")
    print("  2. Через Admin API (HTTPS + ADMIN_TOKEN)")
    via = "wrangler" if ask("Способ", "1") != "2" else "api"
    env = ensure_worker_env(need_admin=True) if via == "api" else None
    if via == "api" and not env:
        return
    base_args = ["--via", via]
    if via == "wrangler":
        db_name = ask("Имя базы D1", "shiftplan-db")
        base_args.extend(["--db-name", db_name])
    print("  1. Показать список зарегистрированных устройств")
    print("  2. Удалить устройство по UUID")
    choice = ask("Выбор", "1")
    if choice == "1":
        run_tool(py(root, "manage_devices.py", *base_args, "list"), root, extra_env=env)
    elif choice == "2":
        uuid = ask_uuid("UUID устройства для удаления")
        if uuid:
            run_tool(
                py(root, "manage_devices.py", *base_args, "delete", uuid),
                root,
                extra_env=env,
                confirm_label=f"Удалить устройство {uuid}?",
                default_confirm=False,
            )


def action_messages(root: Path) -> None:
    print("  1. Показать последние сообщения и статистику (можно через Wrangler без токена)")
    print("  2. Отправить новость или уведомление об обновлении (Admin API)")
    print("  3. Отозвать сообщение по ID (Admin API)")
    choice = ask("Выбор", "1")
    if choice == "1":
        use_wrangler = ask_yes_no("Запросить напрямую через Wrangler D1 (без ADMIN_TOKEN)?", default=True)
        if use_wrangler:
            db_name = ask("Имя базы D1", "shiftplan-db")
            run_tool(py(root, "manage_messages.py", "--via", "wrangler", "--db-name", db_name, "list"), root)
        else:
            env = ensure_worker_env(need_admin=True)
            if env:
                run_tool(py(root, "manage_messages.py", "--via", "api", "list"), root, extra_env=env)
    elif choice == "2":
        env = ensure_worker_env(need_admin=True)
        if not env:
            return
        mtype = ask("Тип (news / update)", "news").lower()
        title_en = ask("Заголовок (EN, обязательно)")
        body_en = ask("Текст (EN, обязательно)")
        if not title_en or not body_en:
            print("Отменено: EN заголовок и текст обязательны.")
            return
        cmd = py(root, "manage_messages.py", "send", "--type", mtype, "--title-en", title_en, "--body-en", body_en)
        title_ru = ask("Заголовок (RU, Enter — пропустить)")
        body_ru = ask("Текст (RU, Enter — пропустить)")
        title_uk = ask("Заголовок (UK, Enter — пропустить)")
        body_uk = ask("Текст (UK, Enter — пропустить)")
        if title_ru:
            cmd.extend(["--title-ru", title_ru])
        if body_ru:
            cmd.extend(["--body-ru", body_ru])
        if title_uk:
            cmd.extend(["--title-uk", title_uk])
        if body_uk:
            cmd.extend(["--body-uk", body_uk])
        ttype = ask("Кому (all / version / one / selected)", "one").lower()
        cmd.extend(["--target-type", ttype])
        if ttype != "all":
            tval = ask("Значение цели (UUID / версия / список UUID)")
            if tval:
                cmd.extend(["--target-value", tval])
        url = ask("Ссылка HTTPS (Enter — без ссылки)")
        if url:
            cmd.extend(["--url", url])
        if ask_yes_no("Пометить как важное?", default=False):
            cmd.append("--important")
        if ask_yes_no("Сохранить как черновик (--draft)?", default=True):
            cmd.append("--draft")
        run_tool(cmd, root, extra_env=env)
    elif choice == "3":
        env = ensure_worker_env(need_admin=True)
        if not env:
            return
        mid = ask_uuid("ID сообщения для отзыва")
        if mid:
            run_tool(py(root, "manage_messages.py", "revoke", mid), root, extra_env=env, default_confirm=False)


def action_worker_tool(root: Path) -> None:
    print("  1. Прогнать тесты Worker + Python + offline-проверку обновлений")
    print("  2. Запустить локальный Worker + D1 (wrangler dev --local)")
    print("  3. Сделать SQL-бэкап базы D1")
    print("  4. Задеплоить Worker на Cloudflare (с подтверждением)")
    choice = ask("Выбор", "1")
    if choice == "1":
        run_tool(py(root, "worker_tool.py", "test"), root)
    elif choice == "2":
        run_tool(py(root, "worker_tool.py", "dev"), root)
    elif choice == "3":
        db_name = ask("Имя базы D1", "shiftplan-db")
        out = ask("Файл бэкапа", "shiftplan_d1_backup.sql")
        run_tool(py(root, "worker_tool.py", "backup-d1", "--db-name", db_name, "--out", out), root)
    elif choice == "4":
        run_tool(
            py(root, "worker_tool.py", "deploy", "--confirm"),
            root,
            confirm_label="Точно задеплоить Worker на рабочий Cloudflare?",
            default_confirm=False,
        )


def action_gradle_apk(root: Path) -> None:
    gradlew = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    print("  1. Собрать debug APK (быстрая проверка, ставится рядом)")
    print("  2. Собрать release APK (нужен keystore и пароль)")
    print("  3. Прогнать все unit-тесты (:app:testDebugUnitTest)")
    choice = ask("Выбор", "1")
    if choice == "1":
        run_tool([str(gradlew), ":app:assembleDebug"], root)
    elif choice == "2":
        extra: dict = {}
        if not os.environ.get("STORE_PASSWORD"):
            pw = getpass.getpass("STORE_PASSWORD (ввод скрыт): ")
            if not pw:
                print("Отменено: пароль не введён.")
                return
            extra["STORE_PASSWORD"] = pw
            kpw = getpass.getpass("KEY_PASSWORD (Enter = тот же): ")
            extra["KEY_PASSWORD"] = kpw or pw
        ks = ask("Путь к keystore", str(root / "my-upload-key.jks"))
        extra["KEYSTORE_PATH"] = ks
        run_tool([str(gradlew), ":app:assembleRelease"], root, extra_env=extra)
    elif choice == "3":
        run_tool([str(gradlew), ":app:testDebugUnitTest"], root)


# ─────────────────────────── Реестр всех утилит ───────────────────────────


@dataclass(frozen=True)
class ToolEntry:
    id: str
    category: str
    title: str
    short: str
    details: str
    requires: str
    action: Callable[[Path], None]


TOOLS: List[ToolEntry] = [
    ToolEntry(
        id="build-local",
        category="Релизы и обновления",
        title="Собрать APK локально (БЕЗ GitHub)",
        short="publish_release.py --dry-run",
        details=(
            "Собирает APK и формирует локальный манифест/патчи в папке release_assets/.\n"
            "На GitHub НИЧЕГО не загружается — никто не получит обновление."
        ),
        requires="JDK, keystore (для release), release-signing/update_private_key.pem (или --allow-unsigned для debug)",
        action=action_build_local,
    ),
    ToolEntry(
        id="release-test",
        category="Релизы и обновления",
        title="Выпустить тест-релиз ТОЛЬКО на свой телефон",
        short="publish_release.py --target-device <UUID>",
        details=(
            "Публикует подписанный релиз на GitHub Releases с ограничением targetDeviceUuids.\n"
            "Обновление (со значком ТЕСТ) увидит только указанный UUID (напр., твой телефон),\n"
            "а у остальных (напр., у мамы) покажется «У вас последняя версия»."
        ),
        requires="gh (выполненный gh auth login), JDK, keystore, приватный ключ подписи, UUID телефона",
        action=action_release_targeted,
    ),
    ToolEntry(
        id="promote",
        category="Релизы и обновления",
        title="Открыть проверенный релиз ДЛЯ ВСЕХ (маме)",
        short="publish_release.py --promote <tag>",
        details=(
            "Скачивает update-manifest.json указанного релиза на GitHub,\n"
            "убирает ограничение targetDeviceUuids, переподписывает и перезаливает манифест.\n"
            "Пересобирать APK не нужно — занимает пару секунд."
        ),
        requires="gh auth login, приватный ключ release-signing/update_private_key.pem",
        action=action_promote_release,
    ),
    ToolEntry(
        id="release-all",
        category="Релизы и обновления",
        title="Обычный релиз сразу ДЛЯ ВСЕХ",
        short="publish_release.py",
        details=(
            "Собирает подписанный release APK, делает компактные delta-патчи SPDF1\n"
            "из предыдущих релизов, подписывает update-manifest.json и публикует на GitHub."
        ),
        requires="gh auth login, JDK, keystore, приватный ключ подписи",
        action=action_release_all,
    ),
    ToolEntry(
        id="verify",
        category="Тесты и проверка",
        title="Проверить систему обновлений",
        short="verify_update_system.py",
        details=(
            "Проверяет round-trip патчера SPDF1, защитные правила кода,\n"
            "формат и подпись update-manifest.json (офлайн, онлайн или с полной сверкой SHA-256)."
        ),
        requires="Python 3 (для --launch-check нужен adb и подключённый телефон)",
        action=action_verify_updates,
    ),
    ToolEntry(
        id="test-popup",
        category="Тесты и проверка",
        title="Тестовое уведомление / попап на телефоне",
        short="send_test_update.py",
        details=(
            "Отправляет безопасный предпросмотр уведомления и окна обновления по ADB\n"
            "на подключённый телефон. Ничего не скачивается и не меняется в календаре."
        ),
        requires="adb в PATH и подключённый телефон с отладкой по USB",
        action=action_send_test_update,
    ),
    ToolEntry(
        id="content",
        category="Тесты и проверка",
        title="Обновить контент без пересборки APK",
        short="publish_content.py",
        details=(
            "Публикует подписанный content.json: объявление-баннер,\n"
            "дополнительные праздники или базовые курсы валют без сборки нового APK."
        ),
        requires="приватный ключ подписи (для реальной заливки нужен gh auth login)",
        action=action_publish_content,
    ),
    ToolEntry(
        id="keys",
        category="Тесты и проверка",
        title="Ключи подписи обновлений (ECDSA P-256)",
        short="generate_update_keys.py",
        details=(
            "Создаёт пару ключей в release-signing/ и вписывает публичный ключ в UpdateTrust.kt.\n"
            "Выполняется один раз. НЕ перезаписывайте ключ после установки приложения людям!"
        ),
        requires="openssl (или Python-пакет cryptography)",
        action=action_generate_keys,
    ),
    ToolEntry(
        id="gradle",
        category="Тесты и проверка",
        title="Быстрая сборка Gradle / unit-тесты",
        short="gradlew assembleDebug / testDebugUnitTest",
        details=(
            "Прямой запуск Gradle для быстрой сборки debug/release APK или прогона unit-тестов\n"
            "без создания релизного манифеста и патчей."
        ),
        requires="JDK и Android SDK (для release нужен keystore)",
        action=action_gradle_apk,
    ),
    ToolEntry(
        id="devices",
        category="Cloudflare Worker и рассылки",
        title="Устройства (список / удаление)",
        short="manage_devices.py",
        details=(
            "Показывает зарегистрированные устройства (UUID, модель, версия приложения)\n"
            "или удаляет устройство по UUID через Admin API Cloudflare Worker."
        ),
        requires="SHIFTPLAN_WORKER_URL и SHIFTPLAN_ADMIN_TOKEN (спросятся при запуске)",
        action=action_devices,
    ),
    ToolEntry(
        id="messages",
        category="Cloudflare Worker и рассылки",
        title="Сообщения / новости (список / отправка / отзыв)",
        short="manage_messages.py",
        details=(
            "Управляет входящими новостями и сообщениями об обновлениях\n"
            "на все телефоны, на конкретную версию или на один выбранный UUID."
        ),
        requires="SHIFTPLAN_WORKER_URL и SHIFTPLAN_ADMIN_TOKEN (спросятся при запуске)",
        action=action_messages,
    ),
    ToolEntry(
        id="worker",
        category="Cloudflare Worker и рассылки",
        title="Worker: тесты / dev / бэкап D1 / деплой",
        short="worker_tool.py",
        details=(
            "Запускает автотесты Worker + Python, локальный dev-сервер,\n"
            "экспорт SQL-бэкапа базы D1 или подтверждённый деплой на Cloudflare."
        ),
        requires="node, npx wrangler (для dev/backup/deploy)",
        action=action_worker_tool,
    ),
]


def print_status(root: Path) -> None:
    ver_name, ver_code = read_gradle_version(root)
    priv_ok = (root / "release-signing/update_private_key.pem").is_file()
    pub_ok = is_public_key_set(root)
    ks_ok = (root / "my-upload-key.jks").is_file()

    def mark(ok: bool) -> str:
        return "✓" if ok else "✗"

    print(f"Проект:  ShiftPlan  |  Версия: {ver_name} (code {ver_code})")
    print(
        f"Ключи:   [{mark(ks_ok)}] keystore  "
        f"[{mark(priv_ok)}] private_key.pem  "
        f"[{mark(pub_ok)}] UpdateTrust.kt"
    )
    print(
        f"Утилиты: [{mark(shutil.which('gh') is not None)}] gh  "
        f"[{mark(shutil.which('adb') is not None)}] adb  "
        f"[{mark(shutil.which('openssl') is not None)}] openssl  "
        f"[{mark(shutil.which('node') is not None)}] node"
    )
    w_url = "✓" if os.environ.get("SHIFTPLAN_WORKER_URL") else "·"
    w_tok = "✓" if os.environ.get("SHIFTPLAN_ADMIN_TOKEN") else "·"
    t_dev = "✓" if os.environ.get("SHIFTPLAN_TEST_DEVICE_UUID") else "·"
    print(f"Env:     [{w_url}] SHIFTPLAN_WORKER_URL  [{w_tok}] SHIFTPLAN_ADMIN_TOKEN  [{t_dev}] SHIFTPLAN_TEST_DEVICE_UUID")


def show_info(entry: ToolEntry) -> None:
    print(f"\n═══ {entry.title} [{entry.id}] ═══")
    print(f"Команда:   {entry.short}")
    print(f"Требуется: {entry.requires}")
    print("\nОписание:")
    for line in entry.details.splitlines():
        print(f"  {line}")
    print()


def print_menu(root: Path) -> None:
    print("\n" + "═" * 64)
    print("  ShiftPlan CLI Hub — всё в одном окне")
    print("═" * 64)
    print_status(root)
    print("─" * 64)
    last_cat = ""
    for i, entry in enumerate(TOOLS, start=1):
        if entry.category != last_cat:
            print(f"\n  {entry.category}:")
            last_cat = entry.category
        print(f"   {i:2d}. {entry.title:<46} ({entry.id})")
    print("\n   ?N  — подробное описание пункта N (например: ?2)")
    print("    s  — обновить статус среды")
    print("    0  — выход")
    print("─" * 64)


def main() -> int:
    parser = argparse.ArgumentParser(description="Единая интерактивная CLI-утилита для всех скриптов ShiftPlan")
    parser.add_argument("--status", action="store_true", help="Показать статус проекта и утилит")
    parser.add_argument("--list", action="store_true", help="Вывести список всех утилит")
    parser.add_argument("--info", metavar="ID", default=None, help="Показать описание утилиты по id")
    args = parser.parse_args()

    root = repo_root()
    if args.status:
        print_status(root)
        return 0
    if args.list:
        for entry in TOOLS:
            print(f"{entry.id:<14} {entry.title} — {entry.short}")
        return 0
    if args.info:
        match = next((t for t in TOOLS if t.id == args.info), None)
        if not match:
            print(f"Неизвестный id: {args.info}. Доступны: {', '.join(t.id for t in TOOLS)}", file=sys.stderr)
            return 1
        show_info(match)
        return 0

    while True:
        print_menu(root)
        try:
            raw = input("Выбери пункт: ").strip().lower()
        except (EOFError, KeyboardInterrupt):
            print("\nВыход.")
            return 0
        if raw in ("0", "q", "quit", "exit"):
            print("Выход.")
            return 0
        if raw == "s":
            clear_screen()
            continue
        if raw.startswith("?"):
            key = raw[1:].strip()
            entry = None
            if key.isdigit() and 1 <= int(key) <= len(TOOLS):
                entry = TOOLS[int(key) - 1]
            else:
                entry = next((t for t in TOOLS if t.id == key), None)
            if entry:
                show_info(entry)
            else:
                print(f"Не найден пункт «{key}».")
            input("Нажми Enter чтобы вернуться в меню…")
            continue
        if raw.isdigit() and 1 <= int(raw) <= len(TOOLS):
            entry = TOOLS[int(raw) - 1]
            show_info(entry)
            try:
                entry.action(root)
            except KeyboardInterrupt:
                print("\nОтменено.")
            input("\nНажми Enter чтобы вернуться в меню…")
            continue
        match = next((t for t in TOOLS if t.id == raw), None)
        if match:
            show_info(match)
            try:
                match.action(root)
            except KeyboardInterrupt:
                print("\nОтменено.")
            input("\nНажми Enter чтобы вернуться в меню…")
            continue
        print("Непонятный выбор. Введи номер (1–12), ?номер для справки или 0 для выхода.")


if __name__ == "__main__":
    raise SystemExit(main())
