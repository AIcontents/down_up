#!/usr/bin/env python3
"""
Fault-injection harness for the "top-down integration testing" report.

For every seeded defect the script
  1. copies the production sources and applies the defect (exact text replacement; every "old" fragment
     must occur exactly once, otherwise the script stops),
  2. compiles the mutant,
  3. runs the four test stages (S1..S4) against it and records which stages fail.

The tests are compiled once against the baseline: no defect changes a public signature.
A stage "detects" a defect when at least one of its tests fails (or the run hangs / crashes).

Usage
    python3 tools/defect_matrix.py                 # top-down suite: run everything and write the report
    python3 tools/defect_matrix.py --suite bottomup  # the same defects against the bottom-up suite
    python3 tools/defect_matrix.py --only D01,D11  # run a subset (results are kept in build/matrix/results)
    python3 tools/defect_matrix.py --report-only   # rebuild docs/defect-matrix.md from saved results

Needs JDK 17+ (javac, java) on PATH and the jars in ./lib
(Ubuntu/WSL: tools/setup_libs_ubuntu.sh;  Maven: mvn dependency:copy-dependencies -DoutputDirectory=lib).
"""
import argparse
import concurrent.futures
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC_MAIN = ROOT / "src" / "main" / "java"
SRC_TEST = ROOT / "src" / "test" / "java"
RUNNER = ROOT / "tools" / "StageRunner.java"
BUILD = ROOT / "build" / "matrix"
RESULTS = BUILD / "results"
PKG = "com.example.taskapi"
PKG_DIR = "com/example/taskapi"

CTRL, SVC, REPO, HTTP = "Контроллер", "Сервис", "Репозиторий / БД", "HTTP-адаптер"

SUITES = {
    "topdown": dict(
        stages=[
            ("S1", "Stage1ControllerWithStubServiceTest", "контроллер + заглушка сервиса"),
            ("S2", "Stage2ControllerAndServiceTest", "+ сервис, заглушка репозитория"),
            ("S3", "Stage3FullStackWithDatabaseTest", "+ репозиторий и БД (H2)"),
            ("S4", "Stage4EndToEndHttpTest", "+ реальный HTTP-сервер"),
        ],
        layer_stage={CTRL: "S1", SVC: "S2", REPO: "S3", HTTP: "S4"},
        results=BUILD / "results",
        baseline=BUILD / "baseline.json",
        report_md=ROOT / "docs" / "defect-matrix.md",
        report_json=ROOT / "docs" / "logs" / "defect-matrix.json",
        title="# Матрица внедрённых дефектов — «сверху вниз»",
    ),
    "bottomup": dict(
        stages=[
            ("B1", "Bottom1RepositoryWithDatabaseTest", "репозиторий + БД (драйвер вызывает репозиторий)"),
            ("B2", "Bottom2ServiceWithRepositoryTest", "+ сервис (драйвер вызывает сервис)"),
            ("B3", "Bottom3ControllerWithServiceTest", "+ контроллер (драйвер шлёт HttpRequest)"),
            ("B4", "Bottom4HttpEndToEndTest", "+ HTTP-адаптер (реальный клиент)"),
        ],
        layer_stage={REPO: "B1", SVC: "B2", CTRL: "B3", HTTP: "B4"},
        results=BUILD / "results-bottomup",
        baseline=BUILD / "baseline-bottomup.json",
        report_md=ROOT / "docs" / "defect-matrix-bottomup.md",
        report_json=ROOT / "docs" / "logs" / "defect-matrix-bottomup.json",
        title="# Матрица внедрённых дефектов — «снизу вверх»",
    ),
}

# the active suite (set in main(); "topdown" by default)
STAGES = SUITES["topdown"]["stages"]
LAYER_STAGE = SUITES["topdown"]["layer_stage"]
RESULTS = SUITES["topdown"]["results"]
BASELINE_FILE = SUITES["topdown"]["baseline"]
REPORT_MD = SUITES["topdown"]["report_md"]
REPORT_JSON = SUITES["topdown"]["report_json"]
REPORT_TITLE = SUITES["topdown"]["title"]

DEFECTS = [
    # ------------------------------------------------------------------ controller
    dict(id="D01", layer=CTRL, expected="S1", file="web/TaskController.java",
         title="POST /api/tasks отвечает 200 без заголовка Location вместо 201",
         edits=[('return HttpResponse.created("/api/tasks/" + saved.getId(), toJson(saved));',
                 'return HttpResponse.json(200, toJson(saved));')]),
    dict(id="D02", layer=CTRL, expected="S1", file="web/TaskController.java",
         title="Заголовок из одних пробелов проходит валидацию (isBlank -> isEmpty)",
         edits=[("if (title.isBlank()) {", "if (title.isEmpty()) {")]),
    dict(id="D03", layer=CTRL, expected="S1", file="web/TaskController.java",
         title="Контроллер передаёт в сервис page и size в перепутанном порядке",
         edits=[("Page<Task> result = service.list(status, page, size);",
                 "Page<Task> result = service.list(status, size, page);")]),
    dict(id="D04", layer=CTRL, expected="S1", file="web/TaskController.java",
         title="Недопустимый переход статуса не превращается в 409 (падает в 500)",
         edits=[("} catch (IllegalStatusTransitionException e) {", "} catch (UnsupportedOperationException e) {")]),
    # ------------------------------------------------------------------ service
    dict(id="D05", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="Таблица переходов разрешает «переоткрыть» DONE -> IN_PROGRESS",
         edits=[("ALLOWED.put(TaskStatus.DONE, EnumSet.noneOf(TaskStatus.class));",
                 "ALLOWED.put(TaskStatus.DONE, EnumSet.of(TaskStatus.IN_PROGRESS));")]),
    dict(id="D06", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="Граница срока: «сегодня» считается прошедшей датой (isBefore -> !isAfter)",
         edits=[("if (dueDate != null && dueDate.isBefore(today)) {",
                 "if (dueDate != null && !dueDate.isAfter(today)) {")]),
    dict(id="D07", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="Заголовок не нормализуется (нет strip) ни при сохранении, ни при проверке уникальности",
         edits=[("String title = raw.strip();", "String title = raw;")]),
    dict(id="D08", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="Статистика не дополняет отсутствующие статусы нулями",
         edits=[("for (TaskStatus status : TaskStatus.values()) counts.put(status, 0L);",
                 "// zero-fill removed")]),
    dict(id="D09", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="При PUT проверка уникальности не исключает саму редактируемую задачу",
         edits=[("if (repository.existsActiveWithTitle(title, id)) {",
                 "if (repository.existsActiveWithTitle(title, null)) {")]),
    dict(id="D10", layer=SVC, expected="S2", file="service/DefaultTaskService.java",
         title="Просроченные считаются от системных часов, а не от Clock сервиса",
         edits=[("return repository.findOverdue(LocalDate.now(clock));",
                 "return repository.findOverdue(LocalDate.now());")]),
    # ------------------------------------------------------------------ repository / database
    dict(id="D11", layer=REPO, expected="S3", file="repository/JdbcTaskRepository.java",
         title="SQL «просрочено»: due_date <= ? (сегодняшние задачи считаются просроченными)",
         edits=[("\"due_date < ? AND status IN ('NEW', 'IN_PROGRESS')\"",
                 "\"due_date <= ? AND status IN ('NEW', 'IN_PROGRESS')\"")]),
    dict(id="D12", layer=REPO, expected="S3", file="repository/JdbcTaskRepository.java",
         title="Сортировка списка по priority DESC как по строке (MEDIUM > LOW > HIGH)",
         edits=[('" ORDER BY " + PRIORITY_RANK + " DESC, due_date ASC NULLS LAST, id ASC"',
                 '" ORDER BY priority DESC, due_date ASC NULLS LAST, id ASC"')]),
    dict(id="D13", layer=REPO, expected="S3", file="repository/JdbcTaskRepository.java",
         title="Проверка дубликата не учитывает статус: завершённые задачи блокируют заголовок",
         edits=[("\"SELECT COUNT(*) FROM tasks WHERE LOWER(title) = LOWER(?) AND status IN ('NEW', 'IN_PROGRESS')\"",
                 "\"SELECT COUNT(*) FROM tasks WHERE LOWER(title) = LOWER(?)\"")]),
    dict(id="D14", layer=REPO, expected="S3", file="repository/JdbcTaskRepository.java",
         title="Проверка дубликата собирает SQL конкатенацией строк (ломается на апострофе)",
         edits=[("\"SELECT COUNT(*) FROM tasks WHERE LOWER(title) = LOWER(?) AND status IN ('NEW', 'IN_PROGRESS')\"",
                 "\"SELECT COUNT(*) FROM tasks WHERE LOWER(title) = LOWER('\" + title + \"') AND status IN ('NEW', 'IN_PROGRESS')\""),
                ('+ (excludeId != null ? " AND id <> ?" : "");',
                 '+ (excludeId != null ? " AND id <> " + excludeId : "");'),
                ("            ps.setString(1, title);\n"
                 "            if (excludeId != null) {\n"
                 "                ps.setLong(2, excludeId);\n"
                 "            }\n"
                 "            return readCount(ps) > 0;",
                 "            return readCount(ps) > 0;")]),
    dict(id="D15", layer=REPO, expected="S3", file="repository/Database.java",
         title="Колонка description в схеме VARCHAR(255), а валидация разрешает 1000 символов",
         edits=[("description VARCHAR(1000),", "description VARCHAR(255),")]),
    dict(id="D16", layer=REPO, expected="S3", file="repository/JdbcTaskRepository.java",
         title="Проверка дубликата сравнивает заголовки с учётом регистра (LOWER убран)",
         edits=[("LOWER(title) = LOWER(?)", "title = ?")]),
    # ------------------------------------------------------------------ HTTP adapter
    dict(id="D17", layer=HTTP, expected="S4", file="web/HttpServerAdapter.java",
         title="Content-Length считается в символах, а не в байтах (ломает кириллицу)",
         edits=[("exchange.sendResponseHeaders(response.status(), payload.length);",
                 "exchange.sendResponseHeaders(response.status(), response.body().length());")]),
    dict(id="D18", layer=HTTP, expected="S4", file="web/HttpServerAdapter.java",
         title="Адаптер отбрасывает query string запроса (передаёт только путь)",
         edits=[("exchange.getRequestMethod(), exchange.getRequestURI().toString(), body);",
                 "exchange.getRequestMethod(), exchange.getRequestURI().getPath(), body);")]),
    dict(id="D19", layer=HTTP, expected="S4", file="web/HttpServerAdapter.java",
         title="Тело запроса декодируется как ISO-8859-1 вместо UTF-8",
         edits=[("new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)",
                 "new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1)")]),
]

DEFECT_BY_ID = {d["id"]: d for d in DEFECTS}


# ---------------------------------------------------------------------------------------------- helpers
def sh(cmd, timeout=None):
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def lib_cp(lib):
    return str(Path(lib) / "*")


def java_files(directory):
    return [str(p) for p in Path(directory).rglob("*.java")]


def compile_to(out_dir, sources, classpath, what):
    out_dir.mkdir(parents=True, exist_ok=True)
    proc = sh(["javac", "--release", "17", "-nowarn", "-Xlint:-path", "-cp", classpath, "-d", str(out_dir)] + sources)
    if proc.returncode != 0:
        sys.exit(f"{what} does not compile:\n{proc.stderr}")


def run_stage(main_classes, test_classes, tool_classes, lib, test_class):
    classpath = os.pathsep.join([str(main_classes), str(test_classes), str(tool_classes), lib_cp(lib)])
    started = time.time()
    timed_out = False
    try:
        proc = sh(["java", "-cp", classpath, "StageRunner", f"{PKG}.{test_class}"], timeout=120)
        output = proc.stdout
    except subprocess.TimeoutExpired as exc:
        timed_out = True
        raw = exc.stdout or ""
        output = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else raw
    seconds = round(time.time() - started, 2)

    match = re.search(r"RESULT total=(\d+) succeeded=(\d+) failed=(\d+) skipped=(\d+) millis=(\d+)", output)
    failing = [line[5:].split(" | ")[0] for line in output.splitlines() if line.startswith("FAIL ")]
    if match is None:  # the JVM crashed or hung before it could report: treat as detected
        return dict(total=None, failed=None, detected=True, crashed=not timed_out, timed_out=timed_out,
                    failing_tests=failing, seconds=seconds)
    total, _, failed = int(match.group(1)), int(match.group(2)), int(match.group(3))
    return dict(total=total, failed=failed, detected=failed > 0 or timed_out, crashed=False, timed_out=timed_out,
                failing_tests=sorted(set(failing)), seconds=seconds)


def apply_defect(defect, source_root):
    path = source_root / PKG_DIR / defect["file"]
    text = path.read_text(encoding="utf-8")
    for old, new in defect["edits"]:
        count = text.count(old)
        if count != 1:
            sys.exit(f'{defect["id"]}: the fragment occurs {count} times in {defect["file"]} (must be exactly 1):\n{old!r}')
        text = text.replace(old, new)
    path.write_text(text, encoding="utf-8")


def evaluate(defect, lib, test_classes, tool_classes):
    work = BUILD / "mutants" / defect["id"]
    if work.exists():
        shutil.rmtree(work)
    shutil.copytree(SRC_MAIN, work / "src")
    apply_defect(defect, work / "src")
    compile_to(work / "classes", java_files(work / "src"), lib_cp(lib), f'mutant {defect["id"]}')

    stages = {}
    for key, test_class, _ in STAGES:
        stages[key] = run_stage(work / "classes", test_classes, tool_classes, lib, test_class)
    first = next((key for key, _, _ in STAGES if stages[key]["detected"]), None)
    result = dict(id=defect["id"], layer=defect["layer"], expected=LAYER_STAGE[defect["layer"]], title=defect["title"],
                  stages=stages, first_detected=first)
    RESULTS.mkdir(parents=True, exist_ok=True)
    (RESULTS / f'{defect["id"]}.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    shutil.rmtree(work, ignore_errors=True)
    return result


# ---------------------------------------------------------------------------------------------- report
def cell(stage):
    if not stage["detected"]:
        return "—"
    if stage["timed_out"] or stage["failed"] is None:
        return "✗ (зависание/сбой)"
    return f'✗ {stage["failed"]}/{stage["total"]}'


def build_report(baseline):
    results = []
    for defect in DEFECTS:
        path = RESULTS / f'{defect["id"]}.json'
        if path.exists():
            results.append(json.loads(path.read_text(encoding="utf-8")))
    if not results:
        sys.exit("no results yet: run the script without --report-only first")

    lines = [REPORT_TITLE, "",
             "`✗ k/n` — этап обнаружил дефект (упало k тестов из n); `—` — все тесты этапа прошли (дефект не замечен).", "",
             "| ID | Слой | Внедрённый дефект | " + " | ".join(k for k, _, _ in STAGES) + " | Впервые найден |",
             "|---|---|---|" + "---|" * len(STAGES) + "---|"]
    for r in results:
        cells = " | ".join(cell(r["stages"][k]) for k, _, _ in STAGES)
        lines.append(f'| {r["id"]} | {r["layer"]} | {r["title"]} | {cells} | {r["first_detected"] or "не найден"} |')

    order = [k for k, _, _ in STAGES]
    n = len(results)
    first_counts = {k: sum(1 for r in results if r["first_detected"] == k) for k in order}
    survivors = [r for r in results if r["first_detected"] is None]
    lines += ["", "## Сводка", "", f"Внедрено дефектов: {n}; обнаружено: {n - len(survivors)}; не обнаружено: {len(survivors)}.", "",
              "| Этап | Впервые найдено на этапе | Накопительно | Накопительно, % |", "|---|---|---|---|"]
    cumulative = 0
    for k in order:
        cumulative += first_counts[k]
        lines.append(f"| {k} | {first_counts[k]} | {cumulative} | {round(100 * cumulative / n)}% |")

    lines += ["", "## По слоям", "", "| Слой | Дефектов | Ожидаемый этап | Найдено на ожидаемом этапе | Найдено позже | Не найдено |", "|---|---|---|---|---|---|"]
    for layer in dict.fromkeys(r["layer"] for r in results):
        group = [r for r in results if r["layer"] == layer]
        exp = group[0]["expected"]
        on_time = sum(1 for r in group if r["first_detected"] == r["expected"])
        late = sum(1 for r in group if r["first_detected"] not in (None, r["expected"]))
        lost = sum(1 for r in group if r["first_detected"] is None)
        lines.append(f"| {layer} | {len(group)} | {exp} | {on_time} | {late} | {lost} |")

    lines += ["", "## Какие тесты сработали первыми", ""]
    for r in results:
        first = r["first_detected"]
        if first:
            names = ", ".join(r["stages"][first]["failing_tests"][:3]) or "(сбой JVM)"
            lines.append(f'- **{r["id"]}** ({first}): {names}')
    if baseline:
        lines += ["", "## Контрольный прогон", "", "Эталонная (без дефектов) версия: " +
                  "; ".join(f'{k}: {v["total"] - v["failed"]}/{v["total"]} зелёных за {v["seconds"]} с' for k, v in baseline.items())]

    out = REPORT_MD
    out.parent.mkdir(exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    REPORT_JSON.parent.mkdir(parents=True, exist_ok=True)
    REPORT_JSON.write_text(
        json.dumps(dict(baseline=baseline, defects=results), ensure_ascii=False, indent=2), encoding="utf-8")
    print("\n".join(lines))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--lib", default=str(ROOT / "lib"), help="directory with the jars (default: ./lib)")
    parser.add_argument("--only", default="", help="comma-separated defect ids, e.g. D01,D11")
    parser.add_argument("--jobs", type=int, default=3, help="mutants evaluated in parallel")
    parser.add_argument("--report-only", action="store_true")
    parser.add_argument("--suite", choices=sorted(SUITES), default="topdown",
                        help="which test suite to evaluate: topdown (S1-S4) or bottomup (B1-B4)")
    args = parser.parse_args()
    lib = Path(args.lib)

    global STAGES, LAYER_STAGE, RESULTS, BASELINE_FILE, REPORT_MD, REPORT_JSON, REPORT_TITLE
    suite = SUITES[args.suite]
    STAGES, LAYER_STAGE, RESULTS = suite["stages"], suite["layer_stage"], suite["results"]
    BASELINE_FILE, REPORT_MD, REPORT_JSON, REPORT_TITLE = (
        suite["baseline"], suite["report_md"], suite["report_json"], suite["title"])
    baseline_file = BASELINE_FILE
    if args.report_only:
        build_report(json.loads(baseline_file.read_text(encoding="utf-8")) if baseline_file.exists() else None)
        return

    for tool in ("javac", "java"):
        if shutil.which(tool) is None:
            sys.exit(f"{tool} not found on PATH")
    if not lib.exists():
        sys.exit(f"{lib} not found - see the docstring for how to fill it")

    BUILD.mkdir(parents=True, exist_ok=True)
    baseline_main, test_classes, tool_classes = BUILD / "baseline-main", BUILD / "tests", BUILD / "tools"
    for directory in (baseline_main, test_classes, tool_classes):
        if directory.exists():
            shutil.rmtree(directory)
    compile_to(baseline_main, java_files(SRC_MAIN), lib_cp(lib), "production code")
    compile_to(test_classes, java_files(SRC_TEST), os.pathsep.join([str(baseline_main), lib_cp(lib)]), "tests")
    compile_to(tool_classes, [str(RUNNER)], lib_cp(lib), "StageRunner")

    # control run: the untouched code must be green on every stage, otherwise the matrix means nothing
    baseline = {}
    for key, test_class, _ in STAGES:
        baseline[key] = run_stage(baseline_main, test_classes, tool_classes, lib, test_class)
        if baseline[key]["detected"]:
            sys.exit(f"the baseline is not green on {key}: {baseline[key]}")
        print(f'baseline {key}: {baseline[key]["total"]} tests green in {baseline[key]["seconds"]} s')
    baseline_file.write_text(json.dumps(baseline, ensure_ascii=False, indent=2), encoding="utf-8")

    ids = [i.strip() for i in args.only.split(",") if i.strip()] or [d["id"] for d in DEFECTS]
    unknown = [i for i in ids if i not in DEFECT_BY_ID]
    if unknown:
        sys.exit(f"unknown defect ids: {unknown}")
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futures = {pool.submit(evaluate, DEFECT_BY_ID[i], lib, test_classes, tool_classes): i for i in ids}
        for future in concurrent.futures.as_completed(futures):
            r = future.result()
            print(f'{r["id"]}: first detected at {r["first_detected"]}  ' +
                  " ".join(f'{k}={cell(r["stages"][k])}' for k, _, _ in STAGES), flush=True)
    build_report(baseline)


if __name__ == "__main__":
    main()
