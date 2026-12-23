#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""学通资源导航 -> 学通导航 App：assets 同步脚本。

用法（在 App 仓库根目录执行）:
    python3 tools/sync_nav_assets.py              # 只打印差异（dry-run，不写盘）
    python3 tools/sync_nav_assets.py --apply      # 写入 app/src/main/assets 并校验
    python3 tools/sync_nav_assets.py --self-test  # 不联网，验证改写规则

同步范围（站点 -> App assets，App 内是扁平化布局）:
    beginner.html guides.html jx.html              -> 根目录同名文件
    a/ o/ fq/ missing/ 下的 *.html                 -> 同名目录
    semester/**（含 files/）                       -> 同名目录
    assets 下的 style.css guide.css fq.css missing.css math.js -> assets 根
    assets/katex/**                                -> katex/**
    data/ 下 App 使用的 8 个 json                  -> data/
    icons/ 不在范围内（App 按需从 jsDelivr 取）

HTML 相对链接改写规则:
    目标在同步范围里     -> 改成 App 内相对路径（去掉 assets/ 前缀）
    目标是站点其它页面   -> 改成线上绝对地址 https://3208259164.github.io/XuetongNavigator/<path>
    裸邮箱               -> 加 mailto:
    含空格/引号/加号的值 -> 原样保留（JS 字符串拼接，不能动）
"""
import argparse
import hashlib
import json
import posixpath
import re
import sys
import tempfile
import time
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

SITE_REPO = "3208259164/XuetongNavigator"
SITE_BASE = "https://3208259164.github.io/XuetongNavigator"
DEFAULT_PROXY = "https://gh-proxy.com/"
RAW_HOST = "https://raw.githubusercontent.com"
API_HOST = "https://api.github.com"

REPO_ROOT = Path(__file__).resolve().parent.parent
ASSETS_DIR = REPO_ROOT / "app" / "src" / "main" / "assets"

ROOT_PAGES = ("beginner.html", "guides.html", "jx.html")
HTML_DIRS = ("a", "o", "fq", "missing")
ALL_DIRS = ("semester",)
ASSET_FILES = ("style.css", "guide.css", "fq.css", "missing.css", "math.js")
DATA_FILES = (
    "links.json", "cats.json", "books.json", "bodies.json", "longdesc.json",
    "health-lite.json", "security.json", "security-cats.json",
)

ATTR_RE = re.compile(r'\b(href|src)\s*=\s*"([^"]*)"')
SCHEME_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9+.-]*:")
EMAIL_RE = re.compile(r"^[^/\s@]+@[^/\s@]+\.[A-Za-z]{2,}$")
UNSAFE_CHARS = set(" \t\r\n'\"<>+()\\{}|^`")


# ---------------------------------------------------------------------------
# 站点路径 -> App assets 路径（扁平化）
# ---------------------------------------------------------------------------
def site_to_app(p):
    """返回 App 内相对路径；不在同步范围则返回 None。"""
    if p in ROOT_PAGES:
        return p
    head, _, rest = p.partition("/")
    if head in HTML_DIRS:
        return p if p.endswith(".html") else None
    if head in ALL_DIRS:
        return p
    if head == "assets":
        if rest in ASSET_FILES:
            return rest
        if rest.startswith("katex/"):
            return "katex/" + rest[len("katex/"):]
        return None
    if head == "data" and rest in DATA_FILES:
        return p
    return None


def is_managed(rel):
    """App assets 内相对路径是否归本脚本管理（用于发现站点已删除的旧文件）。"""
    if rel in ROOT_PAGES or rel in ASSET_FILES:
        return True
    head, _, rest = rel.partition("/")
    if head in HTML_DIRS:
        return rel.endswith(".html")
    if head in ALL_DIRS:
        return True
    if head == "katex":
        return True
    if head == "data":
        return rest in DATA_FILES
    return False


def safe_rel(rel):
    """拒绝绝对路径和上跳，保证写盘只落在 assets 目录里。"""
    if not rel or rel.startswith("/"):
        return False
    return ".." not in rel.split("/")


# ---------------------------------------------------------------------------
# HTML 相对链接改写
# ---------------------------------------------------------------------------
def transform_html(text, site_path, app_path, mapping):
    """mapping: 站点相对路径 -> App 相对路径（只含同步范围内的文件）。"""
    d_site = posixpath.dirname(site_path)
    d_app = posixpath.dirname(app_path)

    def repl(m):
        attr, val = m.group(1), m.group(2)
        if not val or val.startswith(("#", "/")) or SCHEME_RE.match(val):
            return m.group(0)
        if any(ch in UNSAFE_CHARS for ch in val):
            return m.group(0)
        if EMAIL_RE.match(val):
            return '%s="mailto:%s"' % (attr, val)
        path, frag, query = val, "", ""
        if "#" in path:
            path, f = path.split("#", 1)
            frag = "#" + f
        if "?" in path:
            path, q = path.split("?", 1)
            query = "?" + q
        if not path:
            return m.group(0)
        tgt = posixpath.normpath(posixpath.join(d_site, path))
        if tgt in mapping:
            newp = posixpath.relpath(mapping[tgt], d_app or ".")
            return '%s="%s%s%s"' % (attr, newp, query, frag)
        return '%s="%s/%s%s%s"' % (attr, SITE_BASE, tgt, query, frag)

    return ATTR_RE.sub(repl, text)


# ---------------------------------------------------------------------------
# 校验
# ---------------------------------------------------------------------------
def verify_links(assets_dir, targets):
    """扫全部目标 HTML 的相对 href/src，必须都能在结果里解析到文件。"""
    errors = []
    pages = refs = 0
    for rel in sorted(targets):
        if not rel.endswith(".html"):
            continue
        pages += 1
        txt = targets[rel].decode("utf-8")
        d = posixpath.dirname(rel)
        for m in ATTR_RE.finditer(txt):
            val = m.group(2)
            if not val or val.startswith(("#", "/")) or SCHEME_RE.match(val):
                continue
            if any(ch in UNSAFE_CHARS for ch in val):
                continue
            p = val.split("#", 1)[0].split("?", 1)[0]
            if not p:
                continue
            refs += 1
            tgt = posixpath.normpath(posixpath.join(d, p))
            if tgt in targets:
                continue
            if is_managed(tgt) or not (assets_dir / tgt).exists():
                errors.append("%s: 相对引用解析不到 %s" % (rel, val))
    return errors, pages, refs


def verify_data(targets, assets_dir):
    """数据快照的自洽检查：count 与数组长度、分类合计等。"""
    errors = []

    def jload(name):
        raw = targets.get("data/" + name)
        if raw is None:
            raw = (assets_dir / "data" / name).read_bytes()
        return json.loads(raw.decode("utf-8"))

    links = jload("links.json")
    n = len(links.get("links", []))
    if links.get("count") != n:
        errors.append("links.json: count=%s 与数组长度 %d 不一致" % (links.get("count"), n))
    cats = jload("cats.json").get("cats", [])
    csum = sum(int(c.get("count", 0)) for c in cats)
    if csum != n:
        errors.append("cats.json: 分类合计 %d 与 links 条数 %d 不一致" % (csum, n))
    books = jload("books.json")
    if books.get("count") != len(books.get("books", [])):
        errors.append("books.json: count=%s 与数组长度 %d 不一致" % (books.get("count"), len(books.get("books", []))))
    sec = jload("security.json")
    s_items = len(sec.get("items", []))
    if sec.get("count") != s_items:
        errors.append("security.json: count=%s 与 items 长度 %d 不一致" % (sec.get("count"), s_items))
    sc = jload("security-cats.json")
    sc_sum = sum(int(x.get("count", 0)) for x in sc) if isinstance(sc, list) else -1
    if sc_sum != s_items:
        errors.append("security-cats.json: 分类合计 %s 与 security items 长度 %d 不一致" % (sc_sum, s_items))
    hl = jload("health-lite.json")
    r = hl.get("r")
    if not isinstance(r, dict) or not r:
        errors.append("health-lite.json: r 为空或结构异常")
    elif len(r) != n:
        errors.append("health-lite.json: r 的条数 %d 与 links 条数 %d 不一致" % (len(r), n))
    for name in ("bodies.json", "longdesc.json"):
        d = jload(name)
        if not isinstance(d, dict) or not d:
            errors.append("%s: 为空或结构异常" % name)
    summary = "links %d 条（%d 个分类合计一致）、books %d、security %d（%d 组）、health-lite %s" % (
        n, len(cats), books.get("count"), s_items, len(sc) if isinstance(sc, list) else 0, hl.get("at"))
    return errors, summary


# ---------------------------------------------------------------------------
# 网络
# ---------------------------------------------------------------------------
def git_blob_sha(data):
    h = hashlib.sha1()
    h.update(b"blob %d\0" % len(data))
    h.update(data)
    return h.hexdigest()


def fetch(url, timeout=60, tries=4):
    last = None
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "sync_nav_assets/1.0"})
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.read()
        except Exception as e:  # noqa: BLE001
            last = e
            time.sleep(1.0 + 1.5 * i)
    raise RuntimeError("下载失败 %s: %s" % (url, last))


def api_url(proxy, path):
    return proxy + API_HOST + "/" + path.lstrip("/")


def raw_url(proxy, ref, path):
    return (proxy + RAW_HOST + "/" + SITE_REPO + "/" + urllib.parse.quote(ref, safe="")
            + "/" + urllib.parse.quote(path, safe="/"))


# ---------------------------------------------------------------------------
# 自检（不联网）
# ---------------------------------------------------------------------------
def self_test():
    mapping = {
        "beginner.html": "beginner.html",
        "assets/style.css": "style.css",
        "assets/katex/katex.min.css": "katex/katex.min.css",
        "a/x.html": "a/x.html",
        "missing/a.html": "missing/a.html",
    }
    cases = [
        ('<link rel="stylesheet" href="assets/style.css">',
         "beginner.html", "beginner.html",
         '<link rel="stylesheet" href="style.css">'),
        ('<link rel="stylesheet" href="../assets/style.css">',
         "missing/a.html", "missing/a.html",
         '<link rel="stylesheet" href="../style.css">'),
        ('<link rel="stylesheet" href="../assets/katex/katex.min.css">',
         "missing/a.html", "missing/a.html",
         '<link rel="stylesheet" href="../katex/katex.min.css">'),
        ('<a href="index.html">首页</a>',
         "beginner.html", "beginner.html",
         '<a href="%s/index.html">首页</a>' % SITE_BASE),
        ('<a href="../security-net.html">网络</a><a href="../beginner.html">扫盲</a>',
         "a/x.html", "a/x.html",
         '<a href="%s/security-net.html">网络</a><a href="../beginner.html">扫盲</a>' % SITE_BASE),
        ('<a href="esr@thyrsus.com">mail</a>',
         "beginner.html", "beginner.html",
         '<a href="mailto:esr@thyrsus.com">mail</a>'),
        ("""href="' + esc(t.url) + '" """,
         "beginner.html", "beginner.html",
         """href="' + esc(t.url) + '" """),
        ('<a href="../o/index.html#x">o</a>',
         "missing/a.html", "missing/a.html",
         '<a href="%s/o/index.html#x">o</a>' % SITE_BASE),
    ]
    bad = 0
    for html, sp, ap, want in cases:
        got = transform_html(html, sp, ap, mapping)
        if got != want:
            bad += 1
            print("FAIL", repr(html), "->", repr(got), "expected", repr(want))
    assert site_to_app("assets/style.css") == "style.css"
    assert site_to_app("assets/katex/fonts/KaTeX_Main-Regular.woff2") == "katex/fonts/KaTeX_Main-Regular.woff2"
    assert site_to_app("a/img/env.PNG") is None
    assert site_to_app("data/links.json") == "data/links.json"
    assert site_to_app("data/guides.json") is None
    assert site_to_app("index.html") is None
    assert not safe_rel("../x") and safe_rel("a/x.html")
    print("self-test: %d/%d 通过" % (len(cases) - bad, len(cases)))
    return 1 if bad else 0


# ---------------------------------------------------------------------------
# 主流程
# ---------------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser(description="学通资源导航 -> App assets 同步")
    ap.add_argument("--apply", action="store_true", help="写入 assets（默认只打印差异）")
    ap.add_argument("--ref", default="main", help="站点分支或提交（默认 main）")
    ap.add_argument("--cache", default=None, help="下载缓存目录")
    ap.add_argument("--assets", default=str(ASSETS_DIR), help="App assets 目录")
    ap.add_argument("--workers", type=int, default=5)
    ap.add_argument("--proxy", default=DEFAULT_PROXY, help="GitHub 代理前缀（空串则直连）")
    ap.add_argument("--self-test", action="store_true", help="不联网，只跑改写规则自检")
    args = ap.parse_args()

    if args.self_test:
        return self_test()

    assets_dir = Path(args.assets)
    if not assets_dir.is_dir():
        print("找不到 assets 目录: %s" % assets_dir)
        return 1

    print("[1/4] 读取站点文件树 %s@%s ..." % (SITE_REPO, args.ref))
    tree = json.loads(fetch(api_url(args.proxy, "repos/%s/git/trees/%s?recursive=1" % (
        SITE_REPO, urllib.parse.quote(args.ref, safe="")))).decode("utf-8"))
    if tree.get("truncated"):
        print("站点 tree 被截断，无法可靠同步")
        return 1
    blobs = {x["path"]: x for x in tree.get("tree", []) if x.get("type") == "blob"}
    mapping = {}
    for p in blobs:
        ap_ = site_to_app(p)
        if ap_:
            mapping[p] = ap_
    if not mapping:
        print("没有选中任何文件，检查白名单")
        return 1
    total_bytes = sum(int(blobs[p].get("size", 0)) for p in mapping)
    print("      范围内 %d 个文件，%.2f MB" % (len(mapping), total_bytes / 1048576.0))

    cache_dir = Path(args.cache) if args.cache else (
        Path(tempfile.gettempdir()) / "xuetong_nav_sitecache" / args.ref.replace("/", "_"))
    cache_dir.mkdir(parents=True, exist_ok=True)

    print("[2/4] 下载 / 复用缓存（%s）..." % cache_dir)

    def job(p):
        info = blobs[p]
        sha, size = info.get("sha"), int(info.get("size", 0))
        cf = cache_dir / p
        if cf.exists():
            data = cf.read_bytes()
            if len(data) == size and git_blob_sha(data) == sha:
                return p, data, "cache"
        url = raw_url(args.proxy, args.ref, p)
        data = fetch(url)
        if len(data) != size or git_blob_sha(data) != sha:
            raise RuntimeError("内容校验失败 %s（%d 字节，期望 %d）" % (p, len(data), size))
        cf.parent.mkdir(parents=True, exist_ok=True)
        cf.write_bytes(data)
        return p, data, "download"

    site_data = {}
    n_cache = n_down = 0
    try:
        with ThreadPoolExecutor(max_workers=max(1, args.workers)) as ex:
            futs = [ex.submit(job, p) for p in sorted(mapping)]
            for fu in futs:
                p, data, how = fu.result()
                site_data[p] = data
                n_cache += how == "cache"
                n_down += how == "download"
    except Exception as e:  # noqa: BLE001
        print("下载阶段失败: %s" % e)
        return 1
    print("      完成（新下载 %d，命中缓存 %d）" % (n_down, n_cache))

    print("[3/4] 改写并对比 ...")
    targets = {}
    for sp, ap_ in mapping.items():
        raw = site_data[sp]
        if sp.endswith(".html"):
            txt = transform_html(raw.decode("utf-8"), sp, ap_, mapping)
            targets[ap_] = txt.encode("utf-8")
        else:
            targets[ap_] = raw

    added, modified, same = [], [], 0
    for ap_ in sorted(targets):
        f = assets_dir / ap_
        if not f.exists():
            added.append(ap_)
        elif f.read_bytes() != targets[ap_]:
            modified.append(ap_)
        else:
            same += 1
    removed = []
    for dp, dn, fn in __import__("os").walk(assets_dir):
        for name in fn:
            rel = Path(dp, name).relative_to(assets_dir).as_posix()
            if is_managed(rel) and rel not in targets:
                removed.append(rel)
    removed.sort()

    print("      相同 %d / 修改 %d / 新增 %d / 删除 %d" % (same, len(modified), len(added), len(removed)))
    for tag, lst in (("修改", modified), ("新增", added), ("删除", removed)):
        for rel in lst[:40]:
            print("        %s %s" % (tag, rel))
        if len(lst) > 40:
            print("        ... 连同 %s 共 %d 项" % (tag, len(lst)))

    print("[4/4] 校验 ...")
    errors, pages, refs = verify_links(assets_dir, targets)
    print("      HTML 链接: %d 个页面 / %d 个相对引用，解析失败 %d" % (pages, refs, len(errors)))
    errors2, summary = verify_data(targets, assets_dir)
    print("      数据快照: %s" % summary)
    all_errors = errors + errors2
    for e in all_errors[:30]:
        print("      ! %s" % e)

    if not args.apply:
        if added or modified or removed:
            print("dry-run：未写盘（加 --apply 写入）")
        else:
            print("与站点一致，0 差异（dry-run，未写盘）")
        return 1 if all_errors else 0

    changed = added + modified
    for rel in changed:
        if not safe_rel(rel):
            print("非法路径，已中止: %s" % rel)
            return 1
        dst = assets_dir / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_bytes(targets[rel])
    for rel in removed:
        if not safe_rel(rel):
            print("非法路径，已中止: %s" % rel)
            return 1
        f = assets_dir / rel
        if f.exists():
            f.unlink()
    print("已写入 %d 个文件，删除 %d 个文件" % (len(changed), len(removed)))
    print("校验: %s" % ("通过" if not all_errors else "失败 %d 项" % len(all_errors)))
    return 1 if all_errors else 0


if __name__ == "__main__":
    sys.exit(main())
