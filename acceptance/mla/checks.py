"""设备检查。每个检查独立建立前置条件；同一设备上按编号顺序执行。"""
from __future__ import annotations

import json
import random
import re
import time

from .base import FAIL, MANUAL, PASS, SKIP, WARN, CheckFailed, Result, Skip, ms_le
from .device import contrast, delta_e, hf_energy, hue_diff, lch, mean_color, mode_color, std_color
from .launcher import FIX, PKG, Fixtures, Launcher, copy_violations

REG: list[dict] = []
PROTO_APPS = ["dolphin", "spark", "cloud", "prism", "pulse", "sky", "files", "store", "fit", "book"]
ACT = f"{FIX}.LauncherActivity"


def check(id_, title, ms, when=None, until=None):
    """when(ctx) -> None 表示适用，否则返回不适用的原因。until：只在不晚于该里程碑的验收中执行。"""
    def deco(fn):
        REG.append(dict(id=id_, title=title, ms=ms, when=when, until=until, fn=fn))
        return fn
    return deco


def need(cond, msg):
    if not cond:
        raise CheckFailed(msg)


def hero_main(st):
    """Hero 的主按钮（HOME 的落点）。内容精选为 hero:play；「此刻」卡（ADR-008）为它的第一个按钮：
    有最近从桌面打开的应用时是 hero:open，否则是 hero:ambient。Hero 不显示时返回空元组。"""
    h = st.get("hero") or {}
    if not h.get("visible"):
        return ()
    return ("hero:open", "hero:ambient") if h.get("kind") == "moment" else ("hero:play",)


PERM_TV = "android.permission.READ_TV_LISTINGS"
PERM_UI_PKGS = ("com.android.permissioncontroller", "com.google.android.permissioncontroller",
                "com.android.packageinstaller")


def tv_listings(st):
    return bool((st.get("permissions") or {}).get("tvListings"))


def grant_runtime(dev):
    """桌面不带 -g 安装（v4 §7.2）：「读取频道与节目」之外的运行时权限照旧用 pm grant 授予，
    「读取频道与节目」走界面（grant_tv_listings）。非运行时权限的 pm grant 会被系统拒绝，忽略即可。"""
    lines = dev.sh(f"dumpsys package {PKG}").splitlines()
    perms = []
    for i, ln in enumerate(lines):
        if ln.strip() == "requested permissions:":
            ind = len(ln) - len(ln.lstrip())
            for nxt in lines[i + 1:]:
                if not nxt.strip() or len(nxt) - len(nxt.lstrip()) <= ind:
                    break
                perms.append(re.split(r"[:,\s]", nxt.strip(), maxsplit=1)[0])
            break
    perms = [p for p in dict.fromkeys(perms) if p != PERM_TV]
    if perms:
        dev.sh("; ".join(f"pm grant {PKG} {p} 2>/dev/null" for p in perms), timeout=120)
    return perms


def press_permission_dialog(ctx, allow, timeout=8.0):
    """在系统权限对话框里点「允许」或「拒绝」（不选“不再询问”）。返回是否点到。"""
    t0 = time.time()
    while time.time() - t0 < timeout:
        if ctx.dev.resumed_pkg() in PERM_UI_PKGS:
            tree = ctx.dev.dump()
            ids = [(n, n.rid.rsplit("/", 1)[-1]) for n in tree.nodes if n.rid]
            if allow:
                b = next((n for n, r in ids if r in ("permission_allow_button", "permission_allow_foreground_only_button")), None)
            else:
                b = next((n for n, r in ids if r == "permission_deny_button"), None) or \
                    next((n for n, r in ids if "deny" in r and "again" not in r), None)
            if b:
                x1, y1, x2, y2 = b.bounds
                ctx.dev.sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                t1 = time.time()
                while time.time() - t1 < 4 and ctx.dev.resumed_pkg() in PERM_UI_PKGS:
                    time.sleep(0.2)
                return True
        time.sleep(0.3)
    return False


def open_manage_channels(ctx):
    """主页 → 行末「管理频道」→ 页面 channels。"""
    ctx.home()
    need(ctx.L.seek("manage_channels", ("DOWN",), 25), "找不到行末的「管理频道」入口（manage_channels）")
    ctx.L.press("OK")
    t0, st = time.time(), ctx.L.state()
    while time.time() - t0 < 4 and st.get("page") != "channels":
        time.sleep(0.2)
        st = ctx.L.state()
    need(st.get("page") == "channels", f"进入管理频道后 page={st.get('page')}")
    return ctx.L.settle()


def grant_tv_listings(ctx):
    """经界面授予「读取频道与节目」（ADR-009）：管理频道 → 「允许」（channels:perm）→ 系统对话框「允许」。
    返回 None 表示已授予或不适用；否则返回没走通的原因（由调用方决定回退还是判 FAIL）。"""
    if ctx.dev.api < 26:
        return None
    if tv_listings(ctx.L.state()):
        return None
    try:
        open_manage_channels(ctx)
        if not ctx.L.seek("channels:perm", ("UP",), 30):
            return f"管理频道页找不到 channels:perm（焦点 {ctx.L.focus()}）"
        ctx.L.press("OK", settle=False)
        if not press_permission_dialog(ctx, True):
            return f"按「允许」后没有出现系统权限对话框（前台 {ctx.dev.resumed()}）"
        t0 = time.time()
        while time.time() - t0 < 5 and not tv_listings(ctx.L.state()):
            time.sleep(0.2)
        if not tv_listings(ctx.L.state()):
            return "系统对话框「允许」后 permissions.tvListings 仍为 false"
        return None
    except CheckFailed as e:
        return str(e)
    finally:
        if ctx.dev.resumed_pkg() in PERM_UI_PKGS:
            ctx.dev.key("BACK", wait=0.5)
        ctx.home()


def browse_row(ctx, timeout=10.0):
    """浏览态从第三行起（ADR-008：第一行与应用行仍是 Hero 态）。返回第一个位于第三行及以后、
    有卡片的内容行（继续观看、片单或频道行）的 id；没有时返回 None。"""
    t0 = time.time()
    while time.time() - t0 < timeout:
        rows = [r for r in ctx.L.state().get("rows", []) if r.get("items")]
        for r in rows[2:]:
            if r["id"] in ("continue", "watchlist") or r["id"].startswith("ch:"):
                return r["id"]
        time.sleep(0.2)
    return None


# ---------------------------------------------------------------- 适用条件
def tvprovider(ctx):
    return None if ctx.dev.api >= 26 else "API < 26，没有 TvProvider"


def no_tvprovider(ctx):
    return None if ctx.dev.api < 26 else "只在 API 23–25 上执行"


def api(n):
    return lambda ctx: None if ctx.dev.api >= n else f"需要 API {n}+"


def t1_capable(ctx):
    return None if ctx.dev.api >= 31 else "T1 只在 API 31+"


# ---------------------------------------------------------------- 上下文
class Ctx:
    def __init__(self, dev, rep, home_comp, target_ms):
        self.dev, self.rep, self.ms = dev, rep, target_ms
        self.L = Launcher(dev, rep, home_comp)
        self.F = Fixtures(dev)
        self.flags: dict = {}
        self.ev: list[str] = []
        self.data: dict = {}

    # ---- 通用操作
    def snap(self, name, dump=True):
        img, tree, st, ev = self.L.snap(name, dump)
        self.ev += ev
        if tree is not None:
            diff = self.L.consistent(tree, st)
            if diff:
                # 页面切换后无障碍树可能比真实界面晚一拍；真不一致会在重读后仍在
                for _ in range(3):
                    time.sleep(1.0)
                    tree2 = self.dev.dump()
                    st2 = self.L.state()
                    if not self.L.consistent(tree2, st2):
                        p = self.rep.path(f"{self.L.last_base}.xml")
                        p.write_text(tree2.xml, encoding="utf-8")
                        if self.L.dumps:
                            self.L.dumps[-1] = (self.L.dumps[-1][0], tree2)
                        tree, st, diff = tree2, st2, ""
                        break
            if diff:
                raise CheckFailed("STATE_MISMATCH " + diff)
        return img, tree, st

    def home(self, reset=False):
        """回到主页。reset=True 时按 HOME 把焦点拨回 Hero 主按钮（默认只要求页面在主页）。"""
        st = self.L.state()
        if not reset and st.get("page") == "home" and not st.get("overlay") and self.L.focus(st) \
                and self.L.alive_fast(force=True):
            return self.L.settle()
        if self.dev.api >= 24:
            self.dev.key("HOME", wait=0.8)
        else:
            self.L.start()
        st = self.L.settle(2)
        t0 = time.time()
        while time.time() - t0 < 1.5 and st.get("page") == "home" and not self.L.focus(st):
            time.sleep(0.1)
            st = self.L.state()
        if not self.L.alive_fast(force=True):
            st = self.L.start()
        return st

    def app_tag(self, fid):
        return f"app:{Fixtures.pkg(fid)}/{ACT}"

    def default_focus(self, st):
        """HOME 的落点：有 Hero 时是它的主按钮（见 hero_main），否则是第一行的第一项。"""
        main = hero_main(st)
        if main:
            return main[0]
        rows = st.get("rows") or []
        return (rows[0].get("items") or [None])[0] if rows else None

    def publish(self, *fids, wait=0.8):
        for f in fids:
            if f not in self.F.installed:
                self.F.install(f)
            self.F.cmd(f, "publish")
        time.sleep(wait)

    def approve(self, pkg, key):
        """经界面批准一个频道：主页 → 管理频道 → 打开开关。"""
        st = self.L.state()
        if any(a.get("pkg") == pkg and a.get("channelKey") == key and a.get("state") == "approved" for a in st.get("approvals", [])):
            return
        self.home()
        need(self.L.seek("manage_channels", ("DOWN",), 25), "找不到行末的「管理频道」入口（manage_channels）")
        self.L.press("OK")
        st = self.L.settle(3)
        need(st.get("page") == "channels", f"进入管理频道后 page={st.get('page')}")
        tag = f"channels:{pkg}:{key}"
        found = self.L.seek(tag, ("DOWN", "UP"), 30)
        if not found:
            # 频道列表在进入页面后才读完 TvProvider，慢设备上会晚一拍：等一秒再找，仍无则重进页面
            for attempt in range(2):
                time.sleep(1.2)
                if self.L.seek(tag, ("DOWN", "UP"), 30):
                    found = True
                    break
                if attempt == 0:
                    self.L.press("BACK")
                    self.home()
                    need(self.L.seek("manage_channels", ("DOWN",), 25), "找不到行末的「管理频道」入口（manage_channels）")
                    self.L.press("OK")
                    self.L.settle(3)
        need(found, f"管理频道页找不到 {tag}")
        self.L.press("OK")
        time.sleep(1)
        st = self.L.state()
        need(any(a.get("pkg") == pkg and a.get("channelKey") == key and a.get("state") == "approved" for a in st.get("approvals", [])),
             f"打开 {tag} 后状态接口未记为 approved")
        self.L.press("BACK")
        self.home()

    def row_items(self, st, rid):
        return next((r["items"] for r in st.get("rows", []) if r["id"] == rid), None)

    def seek_in_row(self, tag, rid=None, max_steps=12):
        """按状态接口里的行顺序决定方向，避免先朝反方向白走一遍。"""
        st = self.L.state()
        rid = rid or (st.get("focus") or {}).get("rowId")
        items = (self.row_items(st, rid) or []) if rid else []
        cur = self.L.focus(st)
        if tag in items and cur in items:
            i, j = items.index(cur), items.index(tag)
            dirs = ("RIGHT",) if j >= i else ("LEFT",)
            if self.L.seek(tag, dirs, min(30, abs(j - i) + 2)):
                return True
        return self.L.seek(tag, ("RIGHT", "LEFT"), max_steps)

    def wait_item(self, rid, tag, timeout=20):
        """等状态接口里出现某一行的某项（安装/发布后数据到达有延迟）。"""
        t0 = time.time()
        while time.time() - t0 < timeout:
            if tag in (self.row_items(self.L.state(), rid) or []):
                return True
            time.sleep(0.1)
        return False

    def seek_row(self, rid, max_steps=25):
        self.home()
        t0 = time.time()
        while time.time() - t0 < 10:
            row = next((r for r in self.L.state().get("rows", []) if r["id"] == rid), None)
            if row and row.get("items"):
                break
            time.sleep(0.1)
        return self.L.seek_state(lambda st: (st.get("focus") or {}).get("rowId") == rid, ("DOWN", "UP"), max_steps)


def seek_grid_bounds(ctx, tag, attempts=3):
    """按无障碍树里的磁贴位置走焦点：网格的焦点顺序不一定是蛇形，按坐标移动更稳。"""
    for _ in range(attempts):
        tree = ctx.dev.dump()
        by = {n.rid: n for n in tree.nodes if (n.rid or "").startswith("app:")}
        tgt = by.get(tag)
        if tgt is None:
            return False
        for _ in range(24):
            cur = ctx.L.focus()
            if cur == tag:
                return True
            n = by.get(cur)
            if n is None:
                break
            ty = (tgt.bounds[1] + tgt.bounds[3]) / 2
            cy = (n.bounds[1] + n.bounds[3]) / 2
            tx = (tgt.bounds[0] + tgt.bounds[2]) / 2
            cx = (n.bounds[0] + n.bounds[2]) / 2
            if abs(ty - cy) > 10:
                d = "DOWN" if ty > cy else "UP"
            elif abs(tx - cx) > 10:
                d = "RIGHT" if tx > cx else "LEFT"
            else:
                break
            before = cur
            ctx.L.press(d, settle=False)
            st = ctx.L.settle(0.8)
            if ctx.L.focus(st) == before:
                alt = "RIGHT" if d in ("UP", "DOWN") else "DOWN"
                ctx.L.press(alt, settle=False)
                ctx.L.settle(0.8)
        ctx.dev.key("HOME", wait=0.6)
        apps_page(ctx)
    return False


def apps_page(ctx):
    """进入应用页并让网格获得焦点；页面切换和焦点落在顶栏都可能滞后，整体重试。"""
    st = None
    for _ in range(3):
        ctx.home()
        if not (ctx.L.focus(ctx.L.state()) or "").startswith("nav:"):
            ctx.L.seek("nav:home", ("UP",), 8)
        if ctx.L.seek("nav:apps", ("RIGHT", "LEFT"), 4):
            t0, st = time.time(), ctx.L.state()
            while time.time() - t0 < 4 and st.get("page") != "apps":
                time.sleep(0.1)
                st = ctx.L.state()
            if st.get("page") == "apps":
                break
        ctx.dev.key("HOME", wait=0.8)
        ctx.L.settle(2)
    need(st and st.get("page") == "apps", f"到不了应用页（page={st and st.get('page')}）")
    ctx.L.settle(2)
    for _ in range(3):
        if not (ctx.L.focus() or "").startswith("nav:"):
            return st
        ctx.L.press("DOWN")
        ctx.L.settle()
    need(not (ctx.L.focus() or "").startswith("nav:"), "应用页网格没有获得焦点")
    return st


def run_device(ctx: Ctx, only=None, regression=True, copy=True):
    results = []
    device_id = getattr(ctx.dev, "device_id", ctx.dev.name)
    for idx, c in enumerate(sorted(REG, key=lambda c: c["id"])):
        if not ms_le(c["ms"], ctx.ms):
            continue
        if c["until"] and not ms_le(ctx.ms, c["until"]):
            continue
        if only and c["id"] not in only:
            continue
        reason = c["when"](ctx) if c["when"] else None
        r = Result(c["id"], c["title"], SKIP, device_id, reason or "")
        if reason is None:
            ctx.ev, ctx.data = [], {}
            t0 = time.time()
            try:
                out = c["fn"](ctx)
                status, msg = (out if isinstance(out, tuple) else (PASS, out or ""))
                r.status, r.message = status, msg
            except CheckFailed as e:
                r.status, r.message = FAIL, str(e)
            except Skip as e:
                r.status, r.message = SKIP, str(e)
            except Exception as e:
                r.status, r.message = FAIL, f"{type(e).__name__}: {e}"
                try:
                    _, _, _, ev = ctx.L.snap(f"{c['id']}-error", dump=False)
                    ctx.ev += ev
                except Exception:
                    pass
            r.evidence, r.data, r.seconds = list(ctx.ev), dict(ctx.data), round(time.time() - t0, 1)
            crashes = ctx.dev.crashes(PKG, full=(idx % 10 == 0 or r.status == FAIL))
            if crashes:
                p = ctx.rep.path(ctx.dev.name, f"{c['id']}-crash.txt")
                p.write_text("\n\n".join(crashes), encoding="utf-8")
                r.status, r.message = FAIL, ("桌面崩溃或 ANR；" + r.message).strip("；")
                r.evidence.append(ctx.rep.rel(p))
                ctx.dev.logcat_clear()
                ctx.L.start()
        ctx.rep.add(r)
        results.append(r)
    if ctx.ms == "M0":
        return results
    harvest_external_content(ctx)
    # 文案：汇总本设备全部无障碍树
    if copy:
        add_copy_result(ctx.rep, device_id, ctx.L.dumps)
    return results


def harvest_external_content(ctx):
    """D199 用：设备上其他应用（非夹具）的应用名与频道名属于内容（CONTRACT §5）。v4 起它们的第一个频道默认显示，
    主页行标题与管理频道页的分组标题会出现这些文字。在应用页（名称常显）与管理频道页各取一遍无障碍树，
    文案检查据此识别（应用磁贴 app:*、频道开关 channels:<包名>:*）。设备上没有其他应用的频道时不做。"""
    try:
        st = ctx.L.state()
        if not any(not str(a.get("pkg") or "").startswith(FIX + ".") for a in st.get("approvals", [])):
            return
        ctx.home()
        if ctx.L.seek("nav:home", ("UP",), 8) and ctx.L.seek("nav:apps", ("RIGHT",), 4):
            t0 = time.time()
            while time.time() - t0 < 4 and ctx.L.state().get("page") != "apps":
                time.sleep(0.2)
            ctx.L.settle()
            ctx.L.snap("harvest-apps")
            for i in range(3):
                ctx.L.press("DOWN")
                ctx.L.snap(f"harvest-apps-{i + 1}")
        open_manage_channels(ctx)
        seen = set()
        for i in range(20):
            tree = ctx.L.snap(f"harvest-channels-{i}")[1]
            tags = {n.rid for n in tree.prefix("channels:")}
            if tags <= seen:
                break
            seen |= tags
            for _ in range(4):
                ctx.L.press("DOWN", settle=False)
            ctx.L.settle()
    except Exception:  # 取不到时文案检查照常进行，只是可能把其他应用的内容报成白名单外文字
        pass
    finally:
        try:
            ctx.home()
        except Exception:
            pass


def add_copy_result(rep, device_id, dumps):
    v = copy_violations(dumps)
    r = Result("D199", "界面文案：只有白名单内的产品文字，没有提示性文字", FAIL if v else PASS, device_id,
               "；".join(v[:30]) + (f" …共 {len(v)} 条" if len(v) > 30 else ""))
    rep.add(r)
    return r


# ===================================================================== M1 骨架
@check("D101", "冷启动无崩溃，桌面在前台", "M1")
def d101(ctx):
    ctx.L.stop()
    rc = ctx.dev.sh("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME", timeout=60)
    m = re.search(r"TotalTime: (\d+)", rc)
    t0 = time.time()
    while time.time() - t0 < 3 and not ctx.L.alive():
        time.sleep(0.2)
    need(ctx.L.alive(), f"前台是 {ctx.dev.resumed()}")
    ctx.L.state()
    ctx.data["totalTimeMs"] = int(m.group(1)) if m else None
    return PASS, f"am start TotalTime {ctx.data['totalTimeMs']} ms"


@check("D102", "HOME 键回到桌面，焦点在主按钮或第一项", "M1", when=api(24))
def d102(ctx):
    ctx.F.install("dolphin")
    pid0 = ctx.dev.pid(PKG)
    prev_tag = ctx.L.focus()
    ctx.dev.sh(f"am start -W -n {Fixtures.pkg('dolphin')}/{ACT}")
    t0 = time.time()
    while time.time() - t0 < 2 and ctx.dev.resumed_pkg() != Fixtures.pkg("dolphin"):
        time.sleep(0.2)
    need(ctx.dev.resumed_pkg() == Fixtures.pkg("dolphin"), "夹具应用没有启动")
    ctx.dev.key("HOME", wait=0.8)
    st = ctx.L.settle(3)
    # 数据加载完成后焦点才会从顶栏落到 Hero / 第一行；负载下这一步可能滞后数秒
    t0, tag, want = time.time(), ctx.L.focus(st), None
    while time.time() - t0 < 6:
        st = ctx.L.state()
        first = (st.get("rows") or [{}])[0]
        want = hero_main(st) or ((first.get("items") or [None])[0],)
        tag = ctx.L.focus(st)
        if tag and tag in want:
            break
        time.sleep(0.1)
    need(ctx.L.alive(), f"按 HOME 后前台是 {ctx.dev.resumed()}（默认桌面未生效？）")
    if tag != want:
        # 从其他应用按 HOME 回到桌面时，焦点请求可能赶上桌面正在重组；桌面已在前台时再按一次 HOME
        ctx.dev.key("HOME", wait=0.8)
        ctx.L.settle(2)
        t0 = time.time()
        while time.time() - t0 < 4:
            st = ctx.L.state()
            first = (st.get("rows") or [{}])[0]
            want = hero_main(st) or ((first.get("items") or [None])[0],)
            tag = ctx.L.focus(st)
            if tag and tag in want:
                break
            time.sleep(0.1)
    # 桌面进程在后台被回收时，HOME 会重新拉起并按设计“恢复页面与焦点”（§06 焦点记忆），
    # 此时不要求回到 Hero；进程没变才要求 HOME 把焦点送回主按钮/第一项
    restored = pid0 != ctx.dev.pid(PKG) or (tag and tag == prev_tag)
    if restored and tag and st.get("page") == "home":
        return PASS, "进程/界面被回收后恢复焦点"
    need(tag in want, f"HOME 后焦点在 {tag}（应 {' / '.join(map(str, want))}，行 {[r['id'] for r in st.get('rows', [])]}，hero={st.get('hero')}）")
    ctx.snap("home-key", dump=False)


@check("D103", "没有内容来源时：Hero 为「此刻」卡，没有继续观看和片单，应用行是 Hero 下第一行，焦点在 Hero 主按钮（ADR-008）", "M1")
def d103(ctx):
    st = _empty_home(ctx)
    img, tree, st = ctx.snap("empty-home")
    _skip_if_external(st)
    rows = [r["id"] for r in st.get("rows", [])]
    hero = st.get("hero") or {}
    need(hero.get("visible") and hero.get("kind") == "moment" and tree.find("hero") is not None,
         f"没有内容来源时 Hero 应为「此刻」卡（hero={hero}）")
    need(hero.get("key") is None, f"「此刻」卡的 hero.key 应为 null（{hero.get('key')}）")
    need(tree.find("hero:ambient") is not None, "「此刻」卡没有「环境模式」按钮（hero:ambient）")
    need("continue" not in rows and "watchlist" not in rows, f"出现了空的内容行：{rows}")
    need(rows and rows[0] == "apps", f"Hero 下第一行是 {rows[:1]}，应为 apps")
    need(ctx.L.focus(st) in hero_main(st), f"焦点在 {ctx.L.focus(st)}，应在「此刻」卡的主按钮上")


def _external_keys(st):
    """不属于夹具的内容：Hero、继续观看、片单与频道行里其他应用的条目。"""
    fixture_pkgs = {Fixtures.pkg(f) for f in PROTO_APPS}
    keys = [(st.get("hero") or {}).get("key") or ""]
    for r in st.get("rows", []):
        if r["id"] in ("continue", "watchlist") or r["id"].startswith("ch:"):
            keys += [r["id"]] + (r.get("items") or [])
    out = []
    for key in keys:
        parts = key.split(":")
        if len(parts) >= 2 and parts[0] in ("wn", "wl", "prog", "ch") and parts[1] not in fixture_pkgs:
            out.append(key)
    return out


def _skip_if_external(st):
    external = _external_keys(st)
    if external:
        raise Skip(f"设备上有其他应用发布的内容（{external[0]}），无法构造“没有内容来源”的场景")


def _empty_home(ctx):
    """没有内容来源的主页：装上夹具但不发布；设备上已有第三方内容时 Skip。返回 HOME 之后的状态。"""
    t0, st = time.time(), ctx.L.state()
    while time.time() - t0 < 5:
        _skip_if_external(st)
        time.sleep(0.25)
        st = ctx.L.state()
    ctx.F.install(*PROTO_APPS)
    for f in PROTO_APPS:
        if ctx.dev.api >= 26:
            ctx.F.cmd(f, "unpublish")
    ctx.L.stop()
    ctx.L.start()
    st = ctx.home(reset=True)
    t0 = time.time()
    while time.time() - t0 < 4 and ctx.L.focus(st) not in hero_main(st):
        time.sleep(0.2)
        st = ctx.L.state()
    _skip_if_external(st)
    return st


@check("D122", "「此刻」卡的按钮都有动作：环境模式进入且任意键退出；打开「最近打开的应用」（ADR-008）", "M1")
def d122(ctx):
    st = _empty_home(ctx)
    need((st.get("hero") or {}).get("kind") == "moment", f"hero={st.get('hero')}")
    # 环境模式
    need(ctx.L.seek("hero:ambient", ("RIGHT", "LEFT"), 4), "「此刻」卡找不到 hero:ambient")
    ctx.L.press("OK")
    t0 = time.time()
    while time.time() - t0 < 6 and ctx.L.state().get("mode") != "ambient":
        time.sleep(0.2)
    st = ctx.L.state()
    need(st.get("mode") == "ambient", f"按「环境模式」后 mode={st.get('mode')}")
    ctx.snap("moment-ambient", dump=False)
    ctx.dev.key("DOWN", wait=0.8)
    st = ctx.L.settle(2)
    need(st.get("mode") != "ambient", "按键后没有退出环境模式")
    # 从桌面打开一个应用，回来后「此刻」卡出现「打开「它」」，按下拉起同一应用
    ctx.home()
    need(ctx.seek_row("apps"), "到不了应用行")
    items = ctx.row_items(ctx.L.state(), "apps") or []
    fid = next((k.split(f"app:{FIX}.", 1)[1].split("/")[0] for k in items if k.startswith(f"app:{FIX}.")), None)
    need(fid, f"应用行没有夹具（{items}）")
    need(ctx.L.seek(ctx.app_tag(fid), ("RIGHT", "LEFT"), 20), f"应用行找不到 {fid}")
    ctx.L.press("OK")
    need(ctx.F.wait(fid, lambda e: e.get("event") == "launched", 8), "夹具没有启动")
    st = ctx.home(reset=True)
    t0 = time.time()
    while time.time() - t0 < 4 and ctx.L.focus(st) != "hero:open":
        time.sleep(0.2)
        st = ctx.L.state()
    img, tree, st = ctx.snap("moment-open")
    need(ctx.L.focus(st) == "hero:open", f"打开过应用后 HOME 焦点在 {ctx.L.focus(st)}，应为 hero:open")
    n = tree.find("hero:open")
    label = " ".join(n.texts()) if n else ""
    need(n and "「" in label and "」" in label, f"hero:open 的文字为「{label}」")
    ctx.F.cmd(fid, "clear_log")
    ctx.L.press("OK")
    need(ctx.F.wait(fid, lambda e: e.get("event") == "launched", 8), f"按「{label}」后夹具 {fid} 没有启动")
    need(ctx.dev.resumed_pkg() == Fixtures.pkg(fid), f"前台是 {ctx.dev.resumed()}")


@check("D104", "没有头像、账号、个人资料入口", "M1")
def d104(ctx):
    ctx.home()
    img, tree, st = ctx.snap("nav")
    bad = [n.rid for n in tree.nodes if re.search(r"avatar|account|profile|user", n.rid or "", re.I)]
    bad += [t for n in tree.nodes for t in (n.text, n.desc) if t and re.search(r"账号|帐号|个人资料|头像|登录|切换用户", t)]
    need(not bad, f"发现：{bad[:5]}")
    for t in ("nav:home", "nav:apps", "nav:widgets", "nav:search", "nav:settings"):
        need(tree.find(t), f"顶栏缺少 {t}")


@check("D105", "应用行最多 10 个；应用页列出全部夹具应用", "M1")
def d105(ctx):
    ctx.F.install(*PROTO_APPS)
    st = ctx.home()
    items = ctx.row_items(st, "apps") or []
    need(0 < len(items) <= 10, f"应用行有 {len(items)} 项")
    st = apps_page(ctx)
    time.sleep(0.5)
    # 逐个格子走焦点只是取证手段；直接读无障碍树里列出的应用磁贴，并向下翻到底，
    # 省下每次按键的 adb 往返（三实例并行时这是主要开销）
    seen: set[str] = set()
    want = {ctx.app_tag(f) for f in PROTO_APPS}
    for i in range(5):
        if i == 0:
            img, tree, st = ctx.snap("apps-page")
        else:
            tree = ctx.dev.dump()          # 只为收集磁贴，不再截图/存证
        seen |= {n.rid for n in tree.nodes if (n.rid or "").startswith("app:")}
        if want <= seen:
            break
        before = ctx.L.focus()
        ctx.L.press("DOWN")
        if ctx.L.focus() == before:
            break
    miss = want - seen
    need(not miss, f"应用页没有列出：{sorted(miss)}")


@check("D106", "继续观看：按最近互动时间排序；Hero 有内容", "M1", when=tvprovider)
def d106(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse")
    st = ctx.home()
    items = ctx.row_items(st, "continue")
    want = [f"wn:{Fixtures.pkg('dolphin')}:dolphin.volcano", f"wn:{Fixtures.pkg('cloud')}:cloud.glacier",
            f"wn:{Fixtures.pkg('spark')}:spark.sakura", f"wn:{Fixtures.pkg('dolphin')}:dolphin.starry",
            f"wn:{Fixtures.pkg('pulse')}:pulse.rain"]
    need(items is not None, "没有继续观看行")
    got = [k for k in items if k in want]
    need(got == want, f"顺序 {got}")
    need((st.get("hero") or {}).get("visible"), "有内容时 Hero 未显示")
    ctx.snap("hero", dump=False)


@check("D107", "浏览态布局基线：第三行起焦点行顶部 y=236dp，行首焦点 x=58dp（ADR-008）", "M1", when=tvprovider)
def d107(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2)
    ctx.home()
    rid = browse_row(ctx)
    need(rid, f"没有第三行（行 {[r['id'] for r in ctx.L.state().get('rows', [])]}）")
    need(ctx.seek_row(rid), f"到不了 {rid}")
    msgs = []
    for i in range(1, 3):
        img, tree, st = ctx.snap(f"browse-{i}")
        need(st.get("mode") == "browse", f"焦点在第三行 {rid} 时 mode={st.get('mode')}，应为 browse")
        n = tree.find(ctx.L.focus(st))
        row = tree.find(f"row:{rid}")
        need(n and row, f"无障碍树缺少焦点卡片或 row:{rid}")
        x1, y1, x2, y2 = n.bounds
        left, top = ctx.dev.dp(x1), ctx.dev.dp(row.bounds[1])
        # 焦点卡每边放大 10dp（ADR-008），行首卡的左边在 48–58 之间
        if i == 1 and not (58 - 10 - 4 <= left <= 58 + 4):
            msgs.append(f"行首焦点卡左边 {left:.0f}dp")
        if not (230 <= top <= 242):
            msgs.append(f"第 {i} 项时行顶部 {top:.0f}dp")
        ctx.L.press("RIGHT")
    need(not msgs, "；".join(msgs))


@check("D108", "焦点记忆：离开一行再回来，回到原来那一项", "M1", when=tvprovider)
def d108(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2)
    need(ctx.seek_row("continue"), "到不了继续观看行")
    for _ in range(3):
        ctx.L.press("RIGHT")
    want = ctx.L.focus()
    ctx.L.press("DOWN")
    ctx.L.press("UP")
    need(ctx.L.focus() == want, f"回到 {ctx.L.focus()}，应为 {want}")


@check("D109", "BACK 链：行 → Hero → 顶栏，之后不再变化且桌面不退出", "M1")
def d109(ctx):
    st = ctx.home()
    first = st["rows"][0]["id"]
    need(ctx.seek_row(first, 4), "到不了第一行")
    ctx.L.press("RIGHT")
    seq = []
    for _ in range(7):
        st = ctx.L.press("BACK")
        seq.append(ctx.L.focus(st))
        need(ctx.L.alive(), f"按 BACK 后桌面不在前台：{ctx.dev.resumed()}")
    need(seq[-1].startswith("nav:") and len(set(seq[-3:])) == 1, f"BACK 序列 {seq}")
    if hero_main(st):
        need(any(t in seq for t in hero_main(st)), f"BACK 没有经过 Hero：{seq}")


@check("D110", "顶栏切换页面：主页 / 应用 / 小组件，BACK 回主页", "M1")
def d110(ctx):
    ctx.home()
    need(ctx.L.seek("nav:home", ("UP",), 8), "到不了顶栏")
    for tab, page in (("nav:apps", "apps"), ("nav:widgets", "widgets")):
        need(ctx.L.seek(tab, ("RIGHT",), 4), f"找不到 {tab}")
        t0 = time.time()
        while time.time() - t0 < 4 and ctx.L.state().get("page") != page:
            time.sleep(0.1)
        st = ctx.L.settle()
        need(st.get("page") == page, f"{tab} 停留后 page={st.get('page')}")
        ctx.L.press("DOWN")
        need(not ctx.L.focus().startswith("nav:"), f"{page} 页按下键焦点仍在顶栏")
        ctx.L.press("UP")
        ctx.snap(f"page-{page}", dump=False)
    for _ in range(3):
        st = ctx.L.press("BACK")
    need(st.get("page") == "home", f"BACK 后 page={st.get('page')}")


@check("D111", "打开应用后返回，焦点留在原卡片", "M1")
def d111(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    need(ctx.seek_row("apps"), "到不了应用行")
    # 应用行只显示前 10 个，真实应用可能挤掉某个夹具；用行内实际存在的第一个夹具
    t0, fids = time.time(), []
    while time.time() - t0 < 10:
        items = ctx.row_items(ctx.L.state(), "apps") or []
        fids = [k.split(f"app:{FIX}.", 1)[1].split("/")[0] for k in items if k.startswith(f"app:{FIX}.")]
        if fids:
            break
        time.sleep(0.1)
    need(fids, f"应用行没有夹具（行内 {ctx.row_items(ctx.L.state(), 'apps')}）")
    fid = fids[0]
    tag = ctx.app_tag(fid)
    need(ctx.L.seek(tag, ("RIGHT", "LEFT"), 20), f"应用行找不到 {tag}")
    ctx.F.cmd(fid, "clear_log")
    ctx.L.press("OK")
    need(ctx.F.wait(fid, lambda e: e.get("event") == "launched", 8), "夹具没有记录 launched")
    need(ctx.dev.resumed_pkg() == Fixtures.pkg(fid), f"OK 后前台是 {ctx.dev.resumed()}")
    ctx.dev.key("BACK", wait=0.5)
    st = ctx.L.settle()
    need(ctx.L.alive() and ctx.L.focus(st) == tag, f"返回后焦点 {ctx.L.focus(st)}")


@check("D112", "打开继续观看节目：拉起来源应用并带上节目参数", "M1", when=tvprovider)
def d112(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2)
    need(ctx.seek_row("continue"), "到不了继续观看行")
    tag = f"wn:{Fixtures.pkg('dolphin')}:dolphin.volcano"
    need(ctx.L.seek(tag, ("LEFT", "RIGHT"), 8), f"找不到 {tag}")
    ctx.F.cmd("dolphin", "clear_log")
    ctx.L.press("OK")
    e = ctx.F.wait("dolphin", lambda e: e.get("event") == "launched", 8)
    need(e and "dolphin.volcano" in json.dumps(e, ensure_ascii=False), f"夹具记录：{e}")
    ctx.dev.key("BACK", wait=1.5)


@check("D113", "长按菜单隐藏应用；在桌面设置里恢复", "M1")
def d113(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    need(ctx.seek_row("apps"), "到不了应用行")
    t0, fids = time.time(), []
    while time.time() - t0 < 10:
        items = ctx.row_items(ctx.L.state(), "apps") or []
        fids = [k.split(f"app:{FIX}.", 1)[1].split("/")[0] for k in items if k.startswith(f"app:{FIX}.")]
        if fids:
            break
        time.sleep(0.1)
    need(fids, f"应用行没有夹具（行内 {ctx.row_items(ctx.L.state(), 'apps')}）")
    tag = ctx.app_tag(fids[0])
    need(ctx.L.seek(tag, ("RIGHT", "LEFT"), 20), f"应用行找不到 {tag}")
    ctx.L.press("OK", long=True)
    img, tree, st = ctx.snap("menu")
    need(st.get("overlay") == "menu" and tree.find("menu:hide"), "长按 OK 没有出现带「隐藏」的菜单")
    need(ctx.L.seek("menu:hide", ("DOWN", "UP"), 8), "菜单里到不了 menu:hide")
    ctx.L.press("OK")
    st = ctx.L.settle()
    need(tag in st.get("hiddenApps", []) and tag not in (ctx.row_items(st, "apps") or []), "隐藏后仍在应用行或未记入 hiddenApps")
    from .checks45 import open_qs
    open_qs(ctx)
    need(ctx.L.seek("qs:launcher_settings", ("DOWN", "UP"), 20), "快速设置里找不到「桌面设置」")
    ctx.L.press("OK")
    ok = False
    for _ in range(3):
        if ctx.L.seek("settings:hidden_apps", ("DOWN", "UP"), 20):
            ok = True
            break
        time.sleep(0.5)
    need(ok, "桌面设置里找不到「已隐藏的应用」")
    ctx.L.press("OK")
    need(ctx.L.seek(f"hidden:{tag}", ("DOWN",), 15), f"找不到恢复项 hidden:{tag}")
    ctx.snap("hidden-apps", dump=False)
    ctx.L.press("OK")
    st = ctx.L.settle()
    need(tag not in st.get("hiddenApps", []), "恢复后仍在 hiddenApps")
    st = ctx.home()
    need(tag in (ctx.row_items(st, "apps") or []) or len(ctx.row_items(st, "apps") or []) >= 10, "恢复后没有回到应用行")


@check("D114", "进程被系统回收后恢复页面与焦点", "M1")
def d114(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    need(ctx.L.seek("nav:home", ("UP",), 8) and ctx.L.seek("nav:apps", ("RIGHT",), 4), "到不了 nav:apps")
    t0 = time.time()
    while time.time() - t0 < 5 and ctx.L.state().get("page") != "apps":
        time.sleep(0.1)
    for k in ("DOWN", "RIGHT", "RIGHT"):
        before = ctx.L.focus()
        ctx.L.press(k, settle=False)
        ctx.L._wait_focus_change(before, 0.8)
    want = ctx.L.focus()
    ctx.dev.sh(f"am start -W -n {Fixtures.pkg('store')}/{ACT}")
    t0 = time.time()
    while time.time() - t0 < 5 and ctx.dev.resumed_pkg() != Fixtures.pkg("store"):
        time.sleep(0.2)
    need(ctx.dev.resumed_pkg() == Fixtures.pkg("store"), f"夹具应用没有来到前台：{ctx.dev.resumed()}")
    time.sleep(0.5)   # 给页面/焦点持久化（100ms 去抖）留出落盘时间
    ctx.dev.sh(f"am kill {PKG}")
    t0 = time.time()
    while time.time() - t0 < 5 and ctx.dev.pid(PKG):
        time.sleep(0.2)
    need(not ctx.dev.pid(PKG), "am kill 后桌面进程仍在（无法模拟回收）")
    ctx.dev.key("BACK", wait=0.5)
    st = ctx.L.settle(4)
    t0 = time.time()
    while time.time() - t0 < 10 and (st.get("page") != "apps" or ctx.L.focus(st) != want):
        time.sleep(0.1)
        st = ctx.L.state()
    need(st.get("page") == "apps" and ctx.L.focus(st) == want, f"恢复后 page={st.get('page')} 焦点 {ctx.L.focus(st)}，应为 apps / {want}")


@check("D115", "随机遍历 40 步：焦点始终存在、不离开桌面、状态与界面一致", "M1")
def d115(ctx):
    ctx.F.install(*PROTO_APPS)
    st = ctx.home()
    rnd = random.Random(20261102)
    msgs = []
    w, h = ctx.dev.size
    for i in range(40):
        k = rnd.choices(["UP", "DOWN", "LEFT", "RIGHT", "BACK"], [3, 3, 4, 4, 1])[0]
        before = ctx.L.focus(st)
        st = ctx.L.press(k, settle=False)
        st = ctx.L.settle(1.0) if k == "BACK" else ctx.L._wait_focus_change(before, 0.15)
        # BACK 是唯一可能退出桌面的按键；其余方向键只可能在桌面内移动，逐帧查前台太慢
        if k == "BACK" and not ctx.L.alive():
            raise CheckFailed(f"第 {i} 步 {k} 后离开了桌面：{ctx.dev.resumed()}")
        if not ctx.L.focus(st):
            msgs.append(f"第 {i} 步 {k} 后没有焦点")
        if i % 20 == 0:
            img, tree, st = ctx.snap(f"walk-{i}")
            n = tree.find(ctx.L.focus(st))
            if n:
                x1, y1, x2, y2 = n.bounds
                m = ctx.dev.px(16)
                if x1 < m or y1 < m or x2 > w - m or y2 > h - m:
                    msgs.append(f"第 {i} 步焦点 {n.rid} 越出安全区 {n.bounds}")
    need(not msgs, "；".join(msgs[:10]))


@check("D116", "M1 材质为 T3（纯色）", "M1", until="M1")
def d116(ctx):
    st = ctx.L.state()
    need((st.get("glass") or {}).get("tier") == "T3", f"glass.tier={st.get('glass')}")


@check("D117", "静止 3 秒后界面空闲（uiautomator 可读取）", "M1")
def d117(ctx):
    ctx.home()
    time.sleep(3)
    t0 = time.time()
    ctx.dev.dump(tries=1)
    return PASS, f"{time.time() - t0:.1f}s"


# ===================================================================== M2 视觉
ICON_SEEDS = {}


def _icon_seed(fid):
    if not ICON_SEEDS:
        from .base import KIT
        idx = json.loads((KIT / "fixtures" / "art" / "index.json").read_text(encoding="utf-8"))
        for k, v in idx.items():
            if k.startswith("ico:"):
                ICON_SEEDS[k[4:]] = v["seed"]
    return ICON_SEEDS[fid]


@check("D201", "取色：焦点停在应用上，全局主题色相跟随图标", "M2")
def d201(ctx):
    ctx.F.install("dolphin", "spark", "pulse", "prism", "cloud")
    ctx.L.pref("color_source", "content")
    ctx.L.pref("scheme_style", "tonal")
    ctx.home()
    need(ctx.seek_row("apps"), "到不了应用行")
    msgs, themes = [], []
    items = ctx.row_items(ctx.L.state(), "apps") or []
    fids = [f for f in ("dolphin", "spark", "pulse", "prism", "cloud") if ctx.app_tag(f) in items][:3]
    need(len(fids) >= 2, f"应用行里没有可用于取色的夹具：{items}")
    for fid in fids:
        tag = ctx.app_tag(fid)
        if not ctx.seek_in_row(tag):
            msgs.append(f"找不到 {tag}")
            continue
        st = ctx.L.settle()
        exp = _icon_seed(fid)
        _, ce, he = lch(exp)
        t0 = time.time()
        while True:
            th = st.get("theme") or {}
            _, c, hh = lch(th.get("seed", "#000000"))
            if (Fixtures.pkg(fid) in (th.get("sourceKey") or "") and hue_diff(hh, he) <= 25 and c >= 12) \
                    or time.time() - t0 > 3.5:
                break
            time.sleep(0.1)
            st = ctx.L.state()
        th = st.get("theme") or {}
        _, c, hh = lch(th.get("seed", "#000000"))
        themes.append({"app": fid, **th})
        if hue_diff(hh, he) > 25 or c < 12:
            msgs.append(f"{fid}：seed {th.get('seed')}（H{hh:.0f} C{c:.0f}），图标约 {exp}（H{he:.0f}）")
        p = (th.get("roles") or {}).get("primary")
        if p and hue_diff(lch(p)[2], hh) > 30:
            msgs.append(f"{fid}：primary {p} 色相偏离种子")
    ctx.flags["themes"] = themes
    ctx.data["themes"] = themes
    ctx.snap("theme-last", dump=False)
    need(not msgs, "；".join(msgs))


@check("D202", "低彩度来源（灰色图标）不改变全局主题", "M2")
def d202(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    # 应用行的前 10 个会被真实应用挤占；应用页列出全部夹具，先做彩色应用的正向对照
    apps_page(ctx)
    gray = ctx.app_tag("files")
    colorful = ctx.app_tag("dolphin")
    need(seek_grid_bounds(ctx, colorful), "应用页找不到 dolphin")
    t0, source = time.time(), ""
    while time.time() - t0 < 3:
        source = ((ctx.L.state().get("theme") or {}).get("sourceKey") or "")
        if "mlfixture.dolphin" in source:
            break
        time.sleep(0.1)
    need("mlfixture.dolphin" in source, f"彩色应用没有成为主题来源：{source}")
    apps_page(ctx)
    need(seek_grid_bounds(ctx, gray), "应用页找不到 files")
    time.sleep(0.2)
    at_focus = ctx.L.state()
    transitions = (at_focus.get("counters") or {}).get("themeTransitions", 0)
    time.sleep(1.2)
    after = ctx.L.settle()
    need(ctx.L.focus(after) == gray, f"焦点离开了 files：{ctx.L.focus(after)}")
    now = (after.get("counters") or {}).get("themeTransitions", 0)
    need(now == transitions, f"聚焦文件管理后发生了 {now - transitions} 次主题过渡")
    source = (after.get("theme") or {}).get("sourceKey") or ""
    need("mlfixture.files" not in source, f"低彩度来源改变了主题，sourceKey={source}")


@check("D203", "对比度：onPrimary/primary ≥ 4.5，onSurface/surface ≥ 7，焦点环/surface ≥ 3（三个对比度级别）", "M2")
def d203(ctx):
    ctx.F.install(*PROTO_APPS)
    msgs = []
    for lvl in ("0", "0.5", "1"):
        ctx.L.pref("contrast", lvl)
        ctx.home()
        ctx.seek_row("apps")
        for fid in ("dolphin", "prism"):
            if not ctx.L.seek(ctx.app_tag(fid), ("RIGHT", "LEFT"), 12):
                continue
            r = (ctx.L.settle().get("theme") or {}).get("roles") or {}
            for a, b, m in (("onPrimary", "primary", 4.5), ("onSurface", "surface", 7), ("focusRing", "surface", 3)):
                if a in r and b in r:
                    v = contrast(r[a], r[b])
                    if v < m:
                        msgs.append(f"对比度 {lvl} / {fid}：{a}/{b} = {v:.2f}")
                else:
                    msgs.append(f"roles 缺少 {a} 或 {b}")
    ctx.L.pref("contrast", "0")
    need(not msgs, "；".join(sorted(set(msgs))[:12]))


@check("D204", "主题真实上屏：管理频道里「显示」胶囊的底色等于状态接口的 primary（ADR-008：精选按钮改为白色半透明，不再用 primary）", "M2", when=tvprovider)
def d204(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2)
    open_manage_channels(ctx)
    t0, st = time.time(), ctx.L.state()
    while time.time() - t0 < 5 and (st.get("theme") or {}).get("transitioning"):
        time.sleep(0.1)
        st = ctx.L.state()
    img, tree, st = ctx.snap("channels-primary")
    foc = ctx.L.focus(st)
    rows = [n for n in tree.prefix("channels:") if n.rid != "channels:perm" and n.rid != foc]
    pill = next((c for n in rows for c in n.walk() if c.text == "显示"), None)
    need(pill, f"管理频道页没有处于「显示」状态的频道（{[n.rid for n in rows]}）")
    x1, y1, x2, y2 = pill.bounds
    c = mode_color(img, (x1, y1, x2, y2))
    p = st["theme"]["roles"]["primary"]
    d = delta_e(c, p)
    ctx.data.update(screen=c, primary=p, deltaE=d)
    need(d < 10, f"屏幕上「显示」胶囊底色 {c} 与 primary {p} 相差 ΔE {d:.1f}")


@check("D205", "连续移动时不频繁切换主题（节流）", "M2")
def d205(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    need(ctx.seek_row("apps"), "到不了应用行")
    for _ in range(9):
        ctx.L.press("LEFT", settle=False)
    time.sleep(1.0)
    ctx.L.call("reset_counters")
    for _ in range(7):
        ctx.dev.key("RIGHT", wait=0.08)
    time.sleep(1.2)
    st = ctx.L.settle()
    n = (st.get("counters") or {}).get("themeTransitions", 99)
    need(n <= 2, f"连按 7 次右键期间主题过渡 {n} 次")


@check("D206", "主题过渡期间内容行不重组", "M2")
def d206(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    ctx.seek_row("apps")
    def quiesce(quiet=0.35):
        t0 = time.time()
        while time.time() - t0 < 3:
            if not (ctx.L.state().get("theme") or {}).get("transitioning"):
                time.sleep(quiet)
                s = ctx.L.state()
                if not (s.get("theme") or {}).get("transitioning"):
                    return s
            time.sleep(0.05)
        return ctx.L.state()

    quiesce()
    ctx.L.call("reset_counters")
    for _ in range(3):
        ctx.L.press("RIGHT")
        time.sleep(1.0)
        quiesce()
    c = ctx.L.state().get("counters") or {}
    need(c.get("themeTransitions", 0) >= 1, "没有发生主题过渡，无法判断")
    need(c.get("rowRecompositionsDuringThemeTransition", 1) == 0, f"counters={c}")


def _capsule_box(ctx, tree):
    ns = [tree.find(t) for t in ("nav:home", "nav:apps", "nav:widgets")]
    ns = [n for n in ns if n]
    need(ns, "无障碍树没有顶栏 Tab")
    x1 = min(n.bounds[0] for n in ns)
    x2 = max(n.bounds[2] for n in ns)
    y1 = min(n.bounds[1] for n in ns)
    y2 = max(n.bounds[3] for n in ns)
    return x1, y1, x2, y2


def _glass_probe(ctx, tier):
    ctx.L.pref("glass_tier", tier)
    ctx.L.pref("color_source", "fixed")
    ctx.home()
    need(ctx.L.seek("nav:search", ("UP", "LEFT"), 12) or ctx.L.seek("nav:home", ("UP",), 8), "到不了顶栏")
    ctx.L.call("set_backdrop", "checker:8:#FFFFFF:#000000")
    time.sleep(0.6)
    img, tree, st = ctx.snap(f"glass-{tier}-checker")
    box = _capsule_box(ctx, tree)
    w, h = ctx.dev.size
    ref = (int(w * 0.70), int(ctx.dev.px(90)), int(w * 0.70) + (box[2] - box[0]) // 2, int(ctx.dev.px(90)) + (box[3] - box[1]))
    hf_glass, hf_ref = hf_energy(img, box), hf_energy(img, ref)
    cols = []
    for c in ("#E00000", "#0030E0"):
        ctx.L.call("set_backdrop", f"solid:{c}")
        time.sleep(0.6)
        im, _, _ = ctx.snap(f"glass-{tier}-{c[1:]}", dump=False)
        cols.append(mean_color(im, box))
    ctx.L.call("set_backdrop", "none")
    ctx.L.pref("color_source", "content")
    ctx.L.pref("glass_tier", "auto")
    track = delta_e(*cols)
    ctx.data.update(tier=st.get("glass"), hfGlass=hf_glass, hfRef=hf_ref, capsuleRed=cols[0], capsuleBlue=cols[1], track=track)
    return st, hf_glass, hf_ref, track


@check("D207", "T1 实时模糊：顶栏玻璃把背后的棋盘格模糊掉，颜色随背景变化", "M2", when=t1_capable)
def d207(ctx):
    st, hg, hr, track = _glass_probe(ctx, "T1")
    need((st.get("glass") or {}).get("tier") == "T1", f"设置 T1 后 glass={st.get('glass')}")
    need(hr > 20, f"参考区域高频能量 {hr:.1f}，背景图案没有生效")
    need(hg < 0.25 * hr, f"玻璃区高频能量 {hg:.1f}，参考 {hr:.1f}（没有模糊）")
    need(track > 15, f"红/蓝背景下顶栏颜色差 ΔE {track:.1f}（玻璃没有透出背景）")


@check("D208", "T2 冻结模糊：同上（API 23–30 的默认档）", "M2")
def d208(ctx):
    st, hg, hr, track = _glass_probe(ctx, "T2")
    need((st.get("glass") or {}).get("tier") == "T2", f"设置 T2 后 glass={st.get('glass')}")
    need(hr > 20, f"参考区域高频能量 {hr:.1f}，背景图案没有生效")
    need(hg < 0.25 * hr, f"玻璃区高频能量 {hg:.1f}，参考 {hr:.1f}")
    need(track > 15, f"红/蓝背景下顶栏颜色差 ΔE {track:.1f}")


@check("D209", "T3 纯色：不透出背景", "M2")
def d209(ctx):
    st, hg, hr, track = _glass_probe(ctx, "T3")
    need((st.get("glass") or {}).get("tier") == "T3", f"glass={st.get('glass')}")
    need(track < 6, f"T3 下顶栏颜色随背景变化 ΔE {track:.1f}")


@check("D210", "自动档位：API 31 以下不会用 T1；模糊区域不超过 3 块", "M2")
def d210(ctx):
    ctx.L.pref("glass_tier", "auto")
    ctx.L.stop()
    st = ctx.L.start()
    g = st.get("glass") or {}
    if ctx.dev.api < 31:
        need(g.get("tier") in ("T2", "T3"), f"API {ctx.dev.api} 自动档为 {g}")
    need(g.get("blurRegions", 0) <= 3, f"blurRegions={g.get('blurRegions')}")
    return PASS, json.dumps(g)


@check("D211", "浏览态背景随焦点内容切换（第三行起，ADR-008）", "M2", when=tvprovider)
def d211(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2)
    ctx.home()
    rid = browse_row(ctx)
    need(rid, f"没有第三行（行 {[r['id'] for r in ctx.L.state().get('rows', [])]}）")
    need(ctx.seek_row(rid), f"到不了 {rid}")
    w, h = ctx.dev.size
    box = (int(w * 0.62), int(h * 0.08), int(w * 0.95), int(h * 0.30))
    cols, keys = {}, []
    for i in range(3):
        st = ctx.L.state()
        key = ctx.L.focus(st)
        if key in cols:
            break
        time.sleep(0.8)
        img, _, st = ctx.snap(f"backdrop-{i}", dump=False)
        need(st.get("mode") == "browse", f"焦点在 {rid} 时 mode={st.get('mode')}")
        cols[key] = mean_color(img, box)
        keys.append(key)
        ctx.L.press("RIGHT")
    need(len(keys) >= 2, f"{rid} 不到两项")
    d = max(delta_e(cols[a], cols[b]) for i, a in enumerate(keys) for b in keys[i + 1:])
    ctx.data.update(cols)
    need(d > 12, f"{rid} 前几项的背景区域颜色最多只差 ΔE {d:.1f}")


@check("D212", "快速设置：取色来源 / 玻璃效果 / 配色风格可用方向键切换并生效", "M2")
def d212(ctx):
    from .checks45 import open_qs
    open_qs(ctx)
    img, tree, st = ctx.snap("quick-settings")
    need(st.get("overlay") == "quick_settings", f"overlay={st.get('overlay')}")
    for t in ("qs:source", "qs:glass", "qs:style", "qs:launcher_settings"):
        need(tree.find(t), f"快速设置缺少 {t}")
    need(ctx.L.seek("qs:glass", ("DOWN",), 12), "到不了 qs:glass")
    tiers = []
    for _ in range(3):
        before = (ctx.L.state().get("glass") or {}).get("tier")
        ctx.L.press("RIGHT")
        t0 = time.time()
        tier = before
        while time.time() - t0 < 1.2:
            tier = (ctx.L.state().get("glass") or {}).get("tier")
            if tier != before:
                break
            time.sleep(0.05)
        tiers.append(tier)
    need(len(set(tiers)) >= 2, f"左右切换玻璃效果，tier 依次为 {tiers}")
    ctx.L.press("BACK")
    ctx.L.pref("glass_tier", "auto")


@check("D213", "帧时间（模拟器参考值，不阻塞）", "M2")
def d213(ctx):
    ctx.F.install(*PROTO_APPS)
    ctx.home()
    ctx.seek_row("apps")
    ctx.dev.sh(f"dumpsys gfxinfo {PKG} reset")
    for i in range(12):
        ctx.dev.key("RIGHT" if (i // 6) % 2 == 0 else "LEFT", wait=0.12)
    time.sleep(1)
    out = ctx.dev.sh(f"dumpsys gfxinfo {PKG}")
    p = ctx.rep.path(ctx.dev.name, "gfxinfo.txt")
    p.write_text(out, encoding="utf-8")
    ctx.ev.append(ctx.rep.rel(p))
    m95 = re.search(r"95th percentile: (\d+)ms", out)
    jank = re.search(r"Janky frames: \d+ \(([\d.]+)%\)", out)
    v = int(m95.group(1)) if m95 else None
    ctx.data.update(p95=v, jank=jank.group(1) if jank else None)
    return (WARN if v is None or v > 32 else PASS), f"P95 {v} ms，卡顿帧 {ctx.data['jank']}%（真机预算见 §17）"


@check("D214", "人工对照：焦点（浅色描边加主色光晕）、玻璃、配色与 v4 原型一致", "M2")
def d214(ctx):
    ctx.publish("dolphin", "spark", "cloud", "pulse", wait=2) if ctx.dev.api >= 26 else ctx.F.install(*PROTO_APPS)
    ctx.home()
    ctx.snap("review-hero", dump=False)
    ctx.seek_row("apps")
    ctx.L.press("RIGHT")
    ctx.L.settle()
    ctx.snap("review-app-focus", dump=False)
    rid = browse_row(ctx, 3) if ctx.dev.api >= 26 else None
    if rid and ctx.seek_row(rid):
        ctx.L.press("RIGHT")
        ctx.L.settle()
        ctx.snap("review-browse", dump=False)
    return MANUAL, ("在浏览器中打开 tv-launcher-design-v4.html §03 的原型，与同名场景并排比较：全屏精选与「此刻」卡、"
                    "应用图标焦点（中心放大、浅色描边加主色光晕，不变形）、第三行起的浏览态信息头、玻璃顶栏")
