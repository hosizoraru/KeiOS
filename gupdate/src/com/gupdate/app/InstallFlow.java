package com.gupdate.app;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.Toast;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 下载与安装这条链路：从「点了下载」到「把系统安装器叫起来」。
 *
 * <p>搬到 Activity 外面，是因为它自己就要持有三样东西——待装的下载队列、完成广播接收器、
 * 权限弹窗回来后要继续的那一条。这些跟列表、筛选、底部栏一点关系都没有，留在
 * {@code MainActivity} 里只会让那个类继续变长。
 */
final class InstallFlow {

    /** One in-flight download: what to call it, and which entry/asset it belongs to. */
    static final class Pending {
        final String label;
        final TrackedItem item;
        final TrackedItem.Asset asset;
        /** 带 Token 自己下的文件；为空表示 DownloadManager 的队列里那份。 */
        final File localFile;
        long downloadId = DownloadHelper.NOT_OURS;

        Pending(String label, TrackedItem item, TrackedItem.Asset asset) {
            this(label, item, asset, null);
        }

        Pending(String label, TrackedItem item, TrackedItem.Asset asset, File localFile) {
            this.label = label;
            this.item = item;
            this.asset = asset;
            this.localFile = localFile;
        }
    }

    private final MainActivity act;
    /** DownloadManager id → 这次下载的上下文，下载完要拿它去核对再装。 */
    private final Map<Long, Pending> pending = new LinkedHashMap<>();
    private BroadcastReceiver receiver;
    /** 安装授权 / 存储权限弹走之前记下的那条，回来接着下。 */
    private TrackedItem pendingItem;
    private TrackedItem.Asset pendingAsset;
    /** 批量更新时的排队：一条下完（成功或失败）再放下一个。 */
    private final java.util.List<TrackedItem> batchQueue = new java.util.ArrayList<>();
    private boolean batchRunning;

    InstallFlow(MainActivity act) {
        this.act = act;
    }

    // ------------------------------------------------------------------ 生命周期

    void attach() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
                    return;
                }
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,
                        DownloadHelper.NOT_OURS);
                Pending done = pending.remove(id);
                if (done == null) return;
                DownloadNotify.stopWatch();
                if (!DownloadHelper.isFinished(act, id)) {
                    String why = DownloadHelper.failReason(act, id);
                    if (why.isEmpty()) why = "系统下载器报告失败";
                    DownloadNotify.failed(act, done.asset == null ? "" : done.asset.name, why);
                    toast("下载失败：" + done.label + "（" + why + "）");
                    advanceBatch();
                    return;
                }
                DownloadNotify.finished(act, done.asset == null ? "" : done.asset.name);
                File landed = DownloadHelper.downloadedFile(
                        done.asset == null ? "" : done.asset.name);
                if (done.asset != null && !DownloadHelper.matchesDigest(landed, done.asset.digest)) {
                    //noinspection ResultOfMethodCallIgnored
                    landed.delete();
                    DownloadNotify.failed(act, done.asset.name, "文件校验不通过，已删除");
                    toast("文件校验不通过，已删除，请再下一次");
                    advanceBatch();
                    return;
                }
                DownloadHelper.cleanOld(act, 3, landed);
                offerInstall(done, id);
                advanceBatch();
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        Intent sticky;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sticky = act.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            sticky = act.registerReceiver(receiver, filter);
        }
        // 注册时如果已经有一条在下，系统会把最后一次的完成意向直接给过来
        if (sticky != null) {
            long id = sticky.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,
                    DownloadHelper.NOT_OURS);
            Pending done = pending.remove(id);
            if (done != null) offerInstall(done, id);
        }
    }

    void detach() {
        DownloadNotify.stopWatch();
        if (receiver == null) return;
        try {
            act.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        receiver = null;
    }

    // ------------------------------------------------------------------ 入口

    void download(final TrackedItem item, final TrackedItem.Asset asset) {
        download(item, asset, false);
    }

    /**
     * @param quiet 批量排队时用：一条一条地“已加入下载”会刷屏，失败仍然照常报。
     */
    void download(final TrackedItem item, final TrackedItem.Asset asset, final boolean quiet) {
        String name = asset.name == null ? "" : asset.name.toLowerCase(Locale.ROOT);
        if (!name.endsWith(".apk")) {
            toast("这个文件不是 APK，交给浏览器处理");
            act.openUrl(asset.url);
            return;
        }
        Settings settings = act.settingsNow();
        // 流量把关：开了「仅 Wi‑Fi 下载」就到这里为止；没开而在移动网络上，本轮问一次。
        if (Traffic.blocked(act, settings)) {
            toast("已开启「仅 Wi-Fi 下载」，等连上无线再下");
            return;
        }
        if (!quiet && Traffic.metered(act) && settings != null
                && !Traffic.askOnce(act, asset.size,
                asset.name == null ? "" : asset.name, () -> download(item, asset, true))) {
            return;
        }
        // 外部下载器开关：开着就不碰内置下载，直接把直链丢给系统浏览器，
        // 让浏览器 / 第三方下载器自己接（它们有自己的续传、多线程和目录选择）。
        if (settings != null && settings.externalDownload) {
            toast("已交给系统浏览器下载");
            act.openUrl(asset.url);
            return;
        }
        if (!Perm.install(act)) {
            pendingItem = item;
            pendingAsset = asset;
            Ui.confirm(act, "需要安装授权",
                    "系统还没允许 G-Update 安装应用，先开启再继续下载？",
                    () -> Perm.openInstallSettings(act));
            return;
        }
        pendingItem = null;
        pendingAsset = null;
        // 有 Token 就走自带的下载：DownloadManager 加不了 Authorization，私有仓库的资产
        // 在它手里只会得到一个 404。公共仓库走这条路也一样能下，省得分两条逻辑。
        String token = TrackStore.token(act);
        if (TokenFetch.usable(token)) {
            startTokenDownload(item, asset, token.trim(), quiet);
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && act.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
                != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(
                    new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 2002);
            toast("需要存储权限才能下载，请再点一次下载");
            return;
        }
        final String label = item.displayName() + " · " + Format.size(asset.size);
        long id = DownloadHelper.enqueue(act, asset, label);
        if (id == DownloadHelper.NOT_OURS) {
            toast("无法创建下载任务，改用浏览器");
            act.openUrl(asset.url);
            return;
        }
        pending.put(id, new Pending(label, item, asset));
        // 系统下载器有自己的通知，但只有一个笼统状态；再发一条带百分比的，两条路就一致了
        DownloadNotify.watch(act, id, asset.name == null ? "" : asset.name,
                () -> retryWithMirror(item, asset, label, id));
        if (!quiet) toast("已加入下载，进度看通知栏");
    }

    /**
     * 批量更新。内部下载模式下排成一条队列：一个下完（成功、失败或校验不过）再放下一个，
     * 每次只占一条下载任务，镜像回退、进度通知、失败原因都还是单条那套，不会互相覆盖。
     *
     * <p>外部下载模式没法把 N 个链接一次丢给浏览器（一次只能发一个 VIEW 意图），
     * 所以改成一张清单：一行一个，点一行跳一次浏览器，装完回来点下一个。
     */
    void batch(final java.util.List<TrackedItem> items) {
        if (items == null || items.isEmpty()) {
            toast("现在没有可更新的条目");
            return;
        }
        Settings settings = act.settingsNow();
        if (settings != null && settings.externalDownload) {
            act.showBatchSheet(items);
            return;
        }
        if (Traffic.blocked(act, settings)) {
            toast("已开启「仅 Wi-Fi 下载」，等连上无线再批量下");
            return;
        }
        if (Traffic.metered(act) && settings != null && !Traffic.askOnce(act,
                totalSize(items), "这 " + items.size() + " 个安装包",
                () -> batch(items))) {
            return;
        }
        if (batchRunning) {
            toast("上一批还在下，等它跑完");
            return;
        }
        if (!Perm.install(act)) {
            Ui.confirm(act, "需要安装授权",
                    "批量更新要装好几个包，先把“允许安装应用”打开再来。",
                    () -> Perm.openInstallSettings(act));
            return;
        }
        batchQueue.clear();
        for (TrackedItem item : items) {
            if (AssetPicker.pick(item, item.packageName) != null) batchQueue.add(item);
        }
        if (batchQueue.isEmpty()) {
            toast("这些条目都没有可下载的安装包");
            return;
        }
        int queued = batchQueue.size();
        batchRunning = true;
        startNextBatch();
        toast(TokenFetch.usable(TrackStore.token(act))
                ? "已排入 " + queued + " 个下载，一个下完自动接下一个"
                : "已排入 " + queued + " 个下载，逐个进行，进度看通知栏");
    }

    /** 批量确认时要报个总量，用户才知道这一下要花多少流量。 */
    private static long totalSize(java.util.List<TrackedItem> items) {
        long total = 0;
        for (TrackedItem item : items) {
            TrackedItem.Asset asset = AssetPicker.pick(item, item.packageName);
            if (asset != null && asset.size > 0) total += asset.size;
        }
        return total;
    }

    private void startNextBatch() {
        while (batchRunning && !batchQueue.isEmpty()) {
            TrackedItem item = batchQueue.remove(0);
            TrackedItem.Asset asset = AssetPicker.pick(item, item.packageName);
            if (asset == null) continue;
            download(item, asset, true);
            return;
        }
        if (batchQueue.isEmpty()) batchRunning = false;
    }

    private void advanceBatch() {
        if (batchRunning) startNextBatch();
    }

    /**
     * 直连失败后的第二跳：换一个镜像地址重下，并把 pending 挪到新 id，完成广播才能接上。
     * 每退一格都记下来，下一包一开始就走能通的那个，不会再演一次这次失败。
     * 退到底（两个代理也都不行）就停，不无限重试。
     */
    private void retryWithMirror(TrackedItem item, TrackedItem.Asset asset, String label,
                                 long failedId) {
        pending.remove(failedId);
        if (asset == null || asset.url == null || asset.url.isEmpty()) return;
        String why = DownloadHelper.failReason(act, failedId);
        if (why.isEmpty()) why = "下载器报错";
        String next = Mirrors.escalate(act, asset.url);
        if (next == null) {
            // 直连和两个镜像都试过了：内置下载在这台机器/这条网络上就是走不通，
            // 交给浏览器是唯一还剩下的路，比留一句“稍后再试”有用。
            toast("内置下载没成功（" + why + "），已改用浏览器");
            act.openUrl(asset.url);
            advanceBatch();
            return;
        }
        TrackedItem.Asset again = new TrackedItem.Asset();
        again.name = asset.name;
        again.size = asset.size;
        again.url = next;
        long id = DownloadHelper.enqueue(act, again, label);
        if (id == DownloadHelper.NOT_OURS) {
            toast("换镜像重下也没能创建任务");
            advanceBatch();
            return;
        }
        pending.put(id, new Pending(label, item, asset));
        DownloadNotify.watch(act, id, asset.name == null ? "" : asset.name,
                () -> retryWithMirror(item, asset, label, id));
        toast("直连失败（" + why + "），已改用镜像重试");
    }

    /** 权限弹窗回来后要不要接着下：只有确实记着一条没做完的才续。 */
    boolean hasPending() {
        return pendingItem != null && pendingAsset != null;
    }

    void resumeAfterPermission() {
        if (!hasPending()) return;
        if (!Perm.install(act) || !Perm.storage(act)) return;
        TrackedItem item = pendingItem;
        TrackedItem.Asset asset = pendingAsset;
        pendingItem = null;
        pendingAsset = null;
        download(item, asset);
    }

    /**
     * 回前台补装：上次下完但界面已经没了，那条记录还躺在盘上。装过、删过、放太久都清掉。
     */
    void resumeStoredInstall() {
        PendingStore.Record record = PendingStore.load(act);
        if (record == null) return;
        if (!record.usable()) {
            PendingStore.clear(act);
            File stale = record.file();
            if (stale != null && stale.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                stale.delete();
            }
            return;
        }
        PendingStore.clear(act);
        InstallFlow.Pending one = new Pending(
                record.label == null || record.label.isEmpty() ? record.assetName : record.label,
                null, null, record.file());
        offerInstall(one, DownloadHelper.NOT_OURS);
    }

    // ------------------------------------------------------------------ 下载完成

    /** 带 Token 的下载：自己拉流，落在应用私有目录，装的时候经 ApkProvider 交出去。 */
    private void startTokenDownload(final TrackedItem item, final TrackedItem.Asset asset,
                                    final String token, final boolean quiet) {
        final String label = item.displayName() + " · " + Format.size(asset.size);
        final String name = asset.name == null ? "" : asset.name;
        final long declared = asset.size;
        // 这条路由自己拉流，系统 DownloadManager 的通知不会出现，进度得自己发一条；
        // 发不出去（通知权限没开）就直说，免得又是一次「点了没反应」。
        boolean shown = DownloadNotify.progress(act, name, 0, declared);
        boolean queued = TokenFetch.busy();
        if (!quiet) {
            if (queued) {
                toast("已排队，前一个下完自动开始");
            } else {
                toast(shown ? "已开始下载，进度看通知栏"
                        : "已开始下载，但通知权限没开，看不到进度");
            }
        }
        TokenFetch.start(act, item, asset, token,
                (done, total) -> DownloadNotify.progress(act, name, done,
                        total > 0 ? total : declared),
                (file, error) -> {
                    if (file == null) {
                        if ("已取消".equals(error)) {
                            DownloadNotify.clear(act);
                            toast("已取消下载");
                            return;
                        }
                        DownloadNotify.failed(act, name, error);
                        toast("下载失败：" + error);
                        advanceBatch();
                        return;
                    }
                    if (!DownloadHelper.matchesDigest(file, asset.digest)) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                        DownloadNotify.failed(act, name, "文件校验不通过，已删除");
                        toast("文件校验不通过，已删除，请再下一次");
                        advanceBatch();
                        return;
                    }
                    DownloadNotify.finished(act, name);
                    // 先落盘再弹框：界面这时可能已经没了，回来还得靠这条记录补装
                    PendingStore.save(act, file, label, item, asset);
                    ApkProvider.cleanOld(act, 3, file);
                    advanceBatch();
                    if (act.isFinishing() || act.isDestroyed()) return;
                    offerInstall(new Pending(label, item, asset, file), DownloadHelper.NOT_OURS);
                    // 弹框已经出来了，盘上那条记录就没用了；用户不装也不会下次再弹
                    PendingStore.clear(act);
                });
    }

    /**
     * The three ways an install dies without an explanation are decided here, before the installer
     * is even opened: the file is not the app we bound, it was signed with another key, or it wants
     * a newer Android than this phone runs. All three are readable from the downloaded file.
     */
    private void offerInstall(final Pending one, final long downloadId) {
        one.downloadId = downloadId;
        final DownloadHelper.ApkInfo apk = one.localFile != null
                ? DownloadHelper.inspectFile(act, one.localFile)
                : DownloadHelper.inspectDownload(act,
                        one.asset == null ? "" : one.asset.name);
        if (apk != null) {
            if (apk.minSdk > Build.VERSION.SDK_INT) {
                Ui.message(act, "装不上：版本要求更高",
                        (one.label == null ? "这个安装包" : one.label)
                                + " 要求 Android API " + apk.minSdk
                                + "，本机是 API " + Build.VERSION.SDK_INT + "。\n\n"
                                + "这不是签名或下载的问题，系统会直接拒绝。可以到仓库里找兼容旧系统的"
                                + "安装包，或者等作者下调 minSdk。");
                return;
            }
            String bound = one.item == null || one.item.packageName == null
                    ? "" : one.item.packageName.trim();
            if (!apk.packageName.isEmpty() && !bound.isEmpty() && !bound.equals(apk.packageName)) {
                Ui.confirm(act, "安装包和绑定不一致",
                        "下载的安装包其实是 " + apk.packageName + "，你给这条绑定的是 " + bound
                                + "。\n\n装下去会变成一个单独的 App，不会更新你原来那个。确定继续？",
                        () -> fireInstaller(one));
                return;
            }
            String target = bound.isEmpty() ? apk.packageName : bound;
            DownloadHelper.ApkInfo installed = DownloadHelper.inspectInstalled(act, target);
            if (installed != null && !installed.signers.isEmpty()
                    && !DownloadHelper.sameSigner(installed, apk)) {
                Ui.message(act, "装不上：签名不一致",
                        "本机 " + target + " 的证书是 " + installed.signerShort()
                                + "…，这个安装包是 " + apk.signerShort() + "…。\n\n"
                                + "Android 不允许用不同证书覆盖安装，会直接报「应用未安装」。"
                                + "想装只能先卸载旧版本，但那会清掉这个 App 的数据——"
                                + "所以更可能是作者换了签名，值得先去仓库确认一下。");
                return;
            }
        }
        fireInstaller(one);
    }

    private void fireInstaller(final Pending one) {
        Settings settings = act.settingsNow();
        if (settings != null && settings.autoInstall) {
            boolean opened = one.localFile != null
                    ? DownloadHelper.installFile(act, one.localFile)
                    : DownloadHelper.install(act, one.downloadId);
            if (!opened) toast("无法启动安装器，请到下载目录手动安装");
            return;
        }
        Ui.confirm(act, "下载完成",
                (one.label == null ? "安装包" : one.label) + " 已下载，现在安装？",
                () -> {
                    boolean opened = one.localFile != null
                            ? DownloadHelper.installFile(act, one.localFile)
                            : DownloadHelper.install(act, one.downloadId);
                    if (!opened) toast("无法启动安装器，请到下载目录手动安装");
                });
    }

    private void toast(String message) {
        Toast.makeText(act, message, Toast.LENGTH_SHORT).show();
    }
}