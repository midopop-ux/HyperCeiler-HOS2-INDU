/*
 * This file is part of HyperCeiler.
 *
 * HyperCeiler is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 */
package com.sevtinge.hyperceiler.libhook.rules.thememanager;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

/**
 * Adds a bottom "Import (.mtz)" button in ThemeTabActivity.
 * Uses button-local WindowInsets so host activity insets are preserved,
 * streams archives to avoid OOM, validates entry paths, and defers
 * sub-resource metadata generation until all previews are extracted.
 */
public class AddThemeImportButton extends BaseHook {

    private static final int REQUEST_CODE_PICK_THEME = 0x4854; // "HT"
    private static final int BUFFER_SIZE = 16384;

    private static final class PendingSubMrm {
        final String name;
        final String subUuid;
        final String sha1;
        final long size;

        PendingSubMrm(String name, String subUuid, String sha1, long size) {
            this.name = name;
            this.subUuid = subUuid;
            this.sha1 = sha1;
            this.size = size;
        }
    }

    @Override
    public void init() {
        Class<?> themeTabCls = findClassIfExists("com.android.thememanager.activity.ThemeTabActivity");
        if (themeTabCls == null) {
            themeTabCls = findClassIfExists("com.android.thememanager.ThemeResourceTabActivity");
        }
        if (themeTabCls == null) {
            XposedLog.w(TAG, getPackageName(), "ThemeTabActivity not found; import button skipped");
            return;
        }

        // 1. Hook onCreate to inject bottom button.
        findAndHookMethod(themeTabCls, "onCreate", Bundle.class, new IMethodHook() {
            @Override
            public void after(HookParam param) {
                if (!(param.getThisObject() instanceof Activity activity)) return;
                new Handler(Looper.getMainLooper()).postDelayed(() -> addImportButton(activity), 300);
            }
        });

        // 2. Hook onActivityResult to handle chosen .mtz file.
        findAndHookMethod(themeTabCls, "onActivityResult", int.class, int.class, Intent.class, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                Object[] args = param.getArgs();
                if (args == null || args.length < 3) return;
                int requestCode = (int) args[0];
                int resultCode = (int) args[1];
                Intent data = (Intent) args[2];

                if (requestCode == REQUEST_CODE_PICK_THEME && resultCode == Activity.RESULT_OK && data != null) {
                    Uri uri = data.getData();
                    if (uri != null && param.getThisObject() instanceof Activity activity) {
                        handlePickedThemeUri(activity, uri);
                        param.setResult(null);
                    }
                }
            }
        });
    }

    private void addImportButton(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        try {
            ViewGroup decorView = (ViewGroup) activity.getWindow().getDecorView();
            if (decorView.findViewWithTag("hyperceiler_theme_import_btn") != null) return;

            Context ctx = activity;

            Button importBtn = new Button(ctx);
            importBtn.setTag("hyperceiler_theme_import_btn");
            importBtn.setText("Import (.mtz)");
            importBtn.setTextColor(Color.WHITE);
            importBtn.setTextSize(16);
            importBtn.setElevation(16f);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#007AFF"));
            bg.setCornerRadius(60f);
            importBtn.setBackground(bg);

            float density = ctx.getResources().getDisplayMetrics().density;
            int btnHeight = (int) (48 * density);
            int marginHoriz = (int) (32 * density);
            int baseMarginBottom = (int) (24 * density);

            int navBarHeight = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsets insets = decorView.getRootWindowInsets();
                if (insets != null) {
                    navBarHeight = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                }
            }
            if (navBarHeight == 0) {
                int resourceId = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
                if (resourceId > 0) {
                    navBarHeight = ctx.getResources().getDimensionPixelSize(resourceId);
                }
            }

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    btnHeight
            );
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.leftMargin = marginHoriz;
            lp.rightMargin = marginHoriz;
            lp.bottomMargin = baseMarginBottom + navBarHeight;
            importBtn.setLayoutParams(lp);

            // Attach inset listener to the button itself so ThemeManager's decorView listener stays intact.
            importBtn.setOnApplyWindowInsetsListener((v, insets) -> {
                int bottomInset = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bottomInset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                } else {
                    bottomInset = insets.getSystemWindowInsetBottom();
                }
                if (v.getLayoutParams() instanceof FrameLayout.LayoutParams currentLp) {
                    int desiredBottom = baseMarginBottom + bottomInset;
                    if (currentLp.bottomMargin != desiredBottom) {
                        currentLp.bottomMargin = desiredBottom;
                        v.setLayoutParams(currentLp);
                    }
                }
                return v.onApplyWindowInsets(insets);
            });

            importBtn.setOnClickListener(v -> openFilePicker(activity));
            decorView.addView(importBtn);
            importBtn.requestApplyInsets();
            XposedLog.i(TAG, getPackageName(), "Added import button to ThemeTabActivity");
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to add import button", t);
        }
    }

    private void openFilePicker(Activity activity) {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            activity.startActivityForResult(Intent.createChooser(intent, "Select .mtz Theme"), REQUEST_CODE_PICK_THEME);
        } catch (Throwable t) {
            Toast.makeText(activity, "Failed to open file picker: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void handlePickedThemeUri(Activity activity, Uri uri) {
        Toast.makeText(activity, "Importing theme...", Toast.LENGTH_SHORT).show();
        Handler mainHandler = new Handler(Looper.getMainLooper());

        new Thread(() -> {
            File tempMtz = null;
            try {
                File cacheDir = activity.getCacheDir();
                tempMtz = new File(cacheDir, "import_temp_" + System.currentTimeMillis() + ".mtz");

                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Unable to open selected file stream");
                    }
                    try (FileOutputStream out = new FileOutputStream(tempMtz)) {
                        byte[] buffer = new byte[BUFFER_SIZE];
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                }

                String themeTitle = processAndInstallMtz(activity, tempMtz);

                mainHandler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Toast.makeText(activity, "Successfully imported: " + themeTitle, Toast.LENGTH_LONG).show();
                    activity.recreate();
                });
            } catch (Throwable t) {
                XposedLog.w(TAG, getPackageName(), "processAndInstallMtz failed", t);
                mainHandler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Toast.makeText(activity, "Import failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (tempMtz != null && tempMtz.exists()) {
                    tempMtz.delete();
                }
            }
        }).start();
    }

    /**
     * Extracts .mtz archive, creates metadata .mrm, places sub-resource modules into .data/content/,
     * extracts previews to .data/preview/, and sends the import completion broadcast.
     */
    private String processAndInstallMtz(Activity activity, File mtzFile) throws Exception {
        File extFiles = activity.getExternalFilesDir(null);
        if (extFiles == null) {
            throw new IOException("External files directory unavailable");
        }
        File themeBaseDir = new File(extFiles, "MIUI/theme/.data");

        File metaThemeDir = new File(themeBaseDir, "meta/theme");
        File contentThemeDir = new File(themeBaseDir, "content/theme");
        File previewThemeDir = new File(themeBaseDir, "preview/theme");
        File rightsThemeDir = new File(themeBaseDir, "rights/theme");

        ensureDir(metaThemeDir);
        ensureDir(contentThemeDir);
        ensureDir(previewThemeDir);
        ensureDir(rightsThemeDir);

        String themeUuid = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();

        String title = "Imported Theme";
        String author = "ThirdParty";
        String designer = "ThirdParty";
        String version = "1.0";
        String description = "Imported via HyperCeiler";

        List<JSONObject> subResources = new ArrayList<>();
        List<PendingSubMrm> pendingSubMrms = new ArrayList<>();
        List<String> builtInThumbnails = new ArrayList<>();
        List<String> builtInPreviews = new ArrayList<>();

        File targetPreviewDir = new File(previewThemeDir, themeUuid);
        ensureDir(targetPreviewDir);

        String sha1Hash = computeSha1(mtzFile);

        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(mtzFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (!isSafeEntryPath(name) || name.startsWith("__MACOSX/")) {
                    XposedLog.w(TAG, getPackageName(), "Skipping unsafe archive entry: " + name);
                    continue;
                }

                if ("description.xml".equals(name)) {
                    byte[] descBytes = readStreamBytes(zis);
                    String xml = new String(descBytes, StandardCharsets.UTF_8);
                    title = extractXmlTag(xml, "title", title);
                    author = extractXmlTag(xml, "author", author);
                    designer = extractXmlTag(xml, "designer", designer);
                    version = extractXmlTag(xml, "version", version);
                    description = extractXmlTag(xml, "description", description);
                } else if (name.startsWith("preview/")) {
                    String previewFileName = new File(name).getName();
                    if (!isSafeFileName(previewFileName)) {
                        continue;
                    }
                    File previewOut = ensureChildFile(targetPreviewDir, previewFileName);
                    writeToFile(previewOut, zis);

                    if (previewFileName.contains("small") || previewFileName.contains("thumbnail")) {
                        builtInThumbnails.add(previewFileName);
                    } else {
                        builtInPreviews.add(previewFileName);
                    }
                } else if (!name.contains("/") && isSafeFileName(name)) {
                    String subUuid = UUID.randomUUID().toString();
                    File subContentDir = ensureChildFile(new File(themeBaseDir, "content"), name);
                    ensureDir(subContentDir);
                    File subContentFile = ensureChildFile(subContentDir, subUuid + ".mrc");
                    String subSha1 = writeToFileAndSha1(subContentFile, zis);

                    JSONObject subRes = new JSONObject();
                    subRes.put("localId", subUuid);
                    subRes.put("resourceCode", name);
                    subRes.put("extraMeta", new JSONObject());
                    subRes.put("metaPath", JSONObject.NULL);
                    subRes.put("contentPath", JSONObject.NULL);
                    subResources.add(subRes);

                    if ("icons".equals(name) || "lockscreen".equals(name) || "wallpaper".equals(name) || "launcher".equals(name)) {
                        pendingSubMrms.add(new PendingSubMrm(name, subUuid, subSha1, subContentFile.length()));
                    }
                }
            }
        }

        if (builtInThumbnails.isEmpty() && !builtInPreviews.isEmpty()) {
            builtInThumbnails.add(builtInPreviews.get(0));
        }

        // Write sub-resource .mrm files after ZIP parsing so preview lists are complete regardless of entry order.
        for (PendingSubMrm pending : pendingSubMrms) {
            try {
                File subMetaDir = ensureChildFile(new File(themeBaseDir, "meta"), pending.name);
                ensureDir(subMetaDir);
                JSONObject subMrm = new JSONObject();
                subMrm.put("localId", pending.subUuid);
                subMrm.put("onlineId", JSONObject.NULL);
                subMrm.put("assemblyId", themeUuid);
                subMrm.put("productId", themeUuid);
                subMrm.put("hash", pending.sha1);
                subMrm.put("platform", 10);
                subMrm.put("size", pending.size);
                subMrm.put("updatedTime", now);
                subMrm.put("version", version);

                JSONObject subTitles = new JSONObject();
                subTitles.put("fallback", title);
                subTitles.put("en_US", title);
                subMrm.put("titles", subTitles);

                JSONObject subAuthors = new JSONObject();
                subAuthors.put("fallback", author);
                subAuthors.put("en_US", author);
                subMrm.put("authors", subAuthors);

                JSONObject subDesigners = new JSONObject();
                subDesigners.put("fallback", designer);
                subDesigners.put("en_US", designer);
                subMrm.put("designers", subDesigners);

                JSONObject subDesc = new JSONObject();
                subDesc.put("fallback", "");
                subMrm.put("descriptions", subDesc);

                JSONObject subThumbs = new JSONObject();
                subThumbs.put("fallback", new JSONArray(builtInThumbnails));
                subMrm.put("builtInThumbnails", subThumbs);

                JSONObject subPrev = new JSONObject();
                subPrev.put("fallback", new JSONArray(builtInPreviews));
                subMrm.put("builtInPreviews", subPrev);

                subMrm.put("thumbnails", new JSONArray());
                subMrm.put("previews", new JSONArray());

                JSONArray parentArray = new JSONArray();
                JSONObject parentObj = new JSONObject();
                parentObj.put("localId", themeUuid);
                parentObj.put("resourceCode", "theme");
                parentObj.put("extraMeta", new JSONObject());
                parentObj.put("metaPath", JSONObject.NULL);
                parentObj.put("contentPath", JSONObject.NULL);
                parentArray.put(parentObj);
                subMrm.put("parentResources", parentArray);

                subMrm.put("subResources", new JSONArray());
                subMrm.put("extraMeta", new JSONObject());
                subMrm.put("metaPath", JSONObject.NULL);
                subMrm.put("contentPath", JSONObject.NULL);
                subMrm.put("rightsPath", JSONObject.NULL);
                subMrm.put("screenRatio", JSONObject.NULL);
                subMrm.put("fontWeight", JSONObject.NULL);
                subMrm.put("miuiAdapterVersion", 2.0);

                File subMrmFile = ensureChildFile(subMetaDir, pending.subUuid + ".mrm");
                try (FileOutputStream subFos = new FileOutputStream(subMrmFile)) {
                    subFos.write(subMrm.toString(2).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable t) {
                XposedLog.w(TAG, getPackageName(), "Failed to create sub-mrm for " + pending.name, t);
            }
        }

        JSONObject mrm = new JSONObject();
        mrm.put("localId", themeUuid);
        mrm.put("onlineId", themeUuid);
        mrm.put("assemblyId", themeUuid);
        mrm.put("productId", themeUuid);
        mrm.put("hash", sha1Hash);
        mrm.put("platform", 10);
        mrm.put("size", mtzFile.length());
        mrm.put("updatedTime", now);
        mrm.put("version", version);

        JSONObject authorsObj = new JSONObject();
        authorsObj.put("fallback", author);
        authorsObj.put("en_US", author);
        authorsObj.put("zh_CN", author);
        mrm.put("authors", authorsObj);

        JSONObject designersObj = new JSONObject();
        designersObj.put("fallback", designer);
        designersObj.put("en_US", designer);
        designersObj.put("zh_CN", designer);
        mrm.put("designers", designersObj);

        JSONObject titlesObj = new JSONObject();
        titlesObj.put("fallback", title);
        titlesObj.put("en_US", title);
        titlesObj.put("zh_CN", title);
        mrm.put("titles", titlesObj);

        JSONObject descriptionsObj = new JSONObject();
        descriptionsObj.put("fallback", description);
        descriptionsObj.put("en_US", description);
        descriptionsObj.put("zh_CN", description);
        mrm.put("descriptions", descriptionsObj);

        JSONObject builtInThumbnailsObj = new JSONObject();
        builtInThumbnailsObj.put("fallback", new JSONArray(builtInThumbnails));
        mrm.put("builtInThumbnails", builtInThumbnailsObj);

        JSONObject builtInPreviewsObj = new JSONObject();
        builtInPreviewsObj.put("fallback", new JSONArray(builtInPreviews));
        mrm.put("builtInPreviews", builtInPreviewsObj);

        mrm.put("thumbnails", new JSONArray());
        mrm.put("previews", new JSONArray());
        mrm.put("parentResources", new JSONArray());
        mrm.put("subResources", new JSONArray(subResources));

        mrm.put("extraMeta", new JSONObject());
        mrm.put("metaPath", JSONObject.NULL);
        mrm.put("contentPath", JSONObject.NULL);
        mrm.put("rightsPath", JSONObject.NULL);
        mrm.put("screenRatio", JSONObject.NULL);
        mrm.put("supportHomeSearchBar", false);
        mrm.put("packageVersion", version);
        mrm.put("packageName", JSONObject.NULL);
        mrm.put("officialIcons", false);
        mrm.put("subResourceType", JSONObject.NULL);
        mrm.put("resSubType", JSONObject.NULL);
        mrm.put("isRearScreenEditable", false);
        mrm.put("supportAon", false);
        mrm.put("wallpaperStyle", 0);
        mrm.put("isSingleResource", false);
        mrm.put("iconsCount", JSONObject.NULL);
        mrm.put("fontWeight", JSONObject.NULL);
        mrm.put("price", -1);
        mrm.put("isBackUpVersion", false);
        mrm.put("themeType", 0);
        mrm.put("isRearScreenNeedLogin", false);
        mrm.put("miuiAdapterVersion", 2.0);

        File mrmFile = ensureChildFile(metaThemeDir, themeUuid + ".mrm");
        try (FileOutputStream fos = new FileOutputStream(mrmFile)) {
            fos.write(mrm.toString(2).getBytes(StandardCharsets.UTF_8));
        }

        File mrcFile = ensureChildFile(contentThemeDir, themeUuid + ".mrc");
        if (!mrcFile.exists() && !mrcFile.createNewFile()) {
            throw new IOException("Failed to create placeholder theme file");
        }

        String rightsXml = "<o-ex:rights xmlns:o-ex=\"http://odrl.net/1.1/ODRL-EX\" " +
                "xmlns:o-dd=\"http://odrl.net/1.1/ODRL-DD\" " +
                "xmlns:oma-dd=\"http://www.openmobilealliance.com/oma-dd\" " +
                "xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\" " +
                "xmlns:xenc=\"http://www.w3.org/2001/04/xmlenc#\" " +
                "o-ex:id=\"hyperceiler_rights\"><o-ex:context><o-dd:version>2.1</o-dd:version>" +
                "<o-dd:uid>" + now + "</o-dd:uid></o-ex:context><o-ex:agreement><o-ex:asset>" +
                "<o-ex:context><o-dd:uid>" + themeUuid + "</o-dd:uid></o-ex:context><o-ex:digest>" +
                "<ds:DigestMethod Algorithm=\"nop\"/><ds:DigestValue/></o-ex:digest><ds:KeyInfo>" +
                "<xenc:EncryptedKey><xenc:EncryptionMethod Algorithm=\"nop\"/><ds:KeyInfo>" +
                "<ds:RetrievalMethod URI=\"nop\"/></ds:KeyInfo><xenc:CipherData><xenc:CipherValue/>" +
                "</xenc:CipherData></xenc:EncryptedKey></ds:KeyInfo></o-ex:asset><o-ex:permission>" +
                "<o-dd:display><o-ex:constraint><o-dd:count>0</o-dd:count></o-ex:constraint></o-dd:display>" +
                "<o-dd:execute><o-ex:constraint><oma-dd:individual><o-ex:context><o-dd:uid>m-1</o-dd:uid>" +
                "</o-ex:context></oma-dd:individual></o-ex:constraint></o-dd:execute><o-dd:export/>" +
                "</o-ex:permission></o-ex:agreement></o-ex:rights>";

        try {
            File mraFileUuid = ensureChildFile(rightsThemeDir, themeUuid + ".mra");
            try (FileOutputStream mraFos = new FileOutputStream(mraFileUuid)) {
                mraFos.write(rightsXml.getBytes(StandardCharsets.UTF_8));
            }
            if (sha1Hash != null && !sha1Hash.isEmpty()) {
                File mraFileHash = ensureChildFile(rightsThemeDir, sha1Hash + ".mra");
                try (FileOutputStream mraFos = new FileOutputStream(mraFileHash)) {
                    mraFos.write(rightsXml.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to write .mra rights file", t);
        }

        Intent broadcast = new Intent("action_resource_import_complete");
        broadcast.setPackage("com.android.thememanager");
        broadcast.putExtra("extra_theme_uuid", themeUuid);
        activity.sendBroadcast(broadcast);

        XposedLog.i(TAG, getPackageName(), "Successfully installed theme: " + title + " (" + themeUuid + ")");
        return title;
    }

    private static void ensureDir(File dir) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Failed to create directory: " + dir.getName());
        }
    }

    private static boolean isSafeEntryPath(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("/") || name.contains("\\")) return false;
        for (String segment : name.split("/")) {
            if ("..".equals(segment)) return false;
        }
        return true;
    }

    private static boolean isSafeFileName(String name) {
        return name != null && !name.isEmpty() && !".".equals(name) && !"..".equals(name)
                && !name.contains("/") && !name.contains("\\");
    }

    private static File ensureChildFile(File parent, String childName) throws IOException {
        String parentCanonical = parent.getCanonicalPath() + File.separator;
        File candidate = new File(parent, childName);
        if (!candidate.getCanonicalPath().startsWith(parentCanonical)) {
            throw new IOException("Blocked invalid archive path: " + childName);
        }
        return candidate;
    }

    private static String extractXmlTag(String xml, String tag, String defaultValue) {
        String quoted = Pattern.quote(tag);
        Pattern pattern = Pattern.compile(
                "<" + quoted + "[^>]*>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?<\\/" + quoted + ">",
                Pattern.DOTALL
        );
        Matcher matcher = pattern.matcher(xml);
        if (matcher.find()) {
            String val = matcher.group(1);
            if (val != null && !val.trim().isEmpty()) {
                return val.trim();
            }
        }
        return defaultValue;
    }

    private static byte[] readStreamBytes(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = is.read(buffer)) != -1) {
            baos.write(buffer, 0, n);
        }
        return baos.toByteArray();
    }

    private static void writeToFile(File out, InputStream is) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
        }
    }

    private static String writeToFileAndSha1(File out, InputStream is) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = is.read(buf)) != -1) {
                md.update(buf, 0, n);
                fos.write(buf, 0, n);
            }
        }
        return bytesToHex(md.digest());
    }

    private static String computeSha1(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            return bytesToHex(md.digest());
        } catch (Exception e) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    private static String bytesToHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
