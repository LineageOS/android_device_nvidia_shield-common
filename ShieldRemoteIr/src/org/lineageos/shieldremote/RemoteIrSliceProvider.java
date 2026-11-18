/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.icu.text.ListFormatter;
import android.net.Uri;
import android.provider.Settings;

import com.android.tv.twopanelsettings.slices.builders.PreferenceSliceBuilder;
import com.android.tv.twopanelsettings.slices.builders.PreferenceSliceBuilder.RowBuilder;
import com.android.tv.twopanelsettings.slices.compat.Slice;
import com.android.tv.twopanelsettings.slices.compat.SliceProvider;

import org.lineageos.shieldremote.ir.CustomCodes;
import org.lineageos.shieldremote.ir.IrCodeLibrary;
import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;
import org.lineageos.shieldremote.ir.RemoteCodeTable;
import org.lineageos.shieldremote.ir.Roles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The settings pages of the infrared remote, which TvSettings shows under "Remotes & accessories"
 * through its bluetooth_ir_entry_slice_uri resource.
 */
public class RemoteIrSliceProvider extends SliceProvider {
    private static final String KEY_VOLUME_CATEGORY = "volume_control";
    private static final String KEY_VOLUME_CEC = "volume_control_cec";
    private static final String KEY_VOLUME_INFRARED = "volume_control_infrared";
    private static final String KEY_POWER_INFRARED = "power_control_infrared";
    private static final String KEY_DEVICES_CATEGORY = "devices";
    private static final String KEY_ROLE_PREFIX = "role_";
    private static final String KEY_TEST = "test";
    private static final String KEY_NONE = "none";
    private static final String KEY_DETECTED_CATEGORY = "detected";
    private static final String KEY_DETECTED_PREFIX = "detected_";
    private static final String KEY_TYPES_CATEGORY = "types";
    private static final String KEY_TYPE_PREFIX = "type_";
    private static final String KEY_CODE_SET_PREFIX = "code_set_";
    private static final String KEY_BRAND_PREFIX = "brand_";
    private static final String KEY_TRY_PREFIX = "try_";
    private static final String KEY_USE_PREFIX = "use_";
    private static final String KEY_CUSTOM_CATEGORY = "custom";
    private static final String KEY_CUSTOM_PREFIX = "custom_";
    private static final String KEY_ADD = "add";
    private static final String KEY_FILES_CATEGORY = "files";
    private static final String KEY_FILE_PREFIX = "file_";
    private static final String KEY_NO_FILE = "no_file";
    private static final String KEY_DELETE = "delete";
    private static final String KEY_MANUAL = "manual";
    private static final String KEY_MENU_CATEGORY = "menu_button";
    private static final String KEY_MENU_PREFIX = "menu_";
    private static final String KEY_MENU_ACTION_PREFIX = "menu_action_";

    private static final Uri ROLE_SLICE_URI =
            Uri.withAppendedPath(RemoteIrController.ROOT_SLICE_URI, "role");
    private static final Uri CUSTOM_SLICE_URI =
            Uri.withAppendedPath(RemoteIrController.ROOT_SLICE_URI, "custom");
    private static final String KEY_CHOICE_GROUP = "choice";
    private static final String KEY_CODE_SET_GROUP = "code_set";

    private static final String[] TYPES = {
        IrCodeLibrary.TYPE_TV,
        IrCodeLibrary.TYPE_RECEIVER,
        IrCodeLibrary.TYPE_SOUNDBAR,
        IrCodeLibrary.TYPE_PROJECTOR,
    };

    /** After waking up, the system takes a while to find the devices on HDMI: look again. */
    private static final long[] DETECTION_DELAYS_MS = {0, 3000, 10000};

    /** Pages are built on a thread that must not read the disk nor wait for the system. */
    private final ScheduledExecutorService mBackground =
            Executors.newSingleThreadScheduledExecutor();
    private RemoteIrController mController;

    @Override
    public boolean onCreateSliceProvider() {
        Context context = getContext();
        mController = RemoteIrController.get(context);
        mBackground.execute(() -> {
            mController.load();
            context.getContentResolver().notifyChange(RemoteIrController.ROOT_SLICE_URI, null);
        });
        return true;
    }

    @Override
    public PendingIntent onCreatePermissionRequest(Uri sliceUri, String callingPackage) {
        return PendingIntent.getActivity(getContext(), 0, new Intent(Settings.ACTION_SETTINGS),
                PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public Slice onBindSlice(Uri sliceUri) {
        Context context = getContext();
        // The slice library lets any caller in. Pages are bound on the thread of the incoming
        // call, so the caller can be checked here.
        if (context.checkCallingPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        PreferenceSliceBuilder builder = new PreferenceSliceBuilder(context, sliceUri);
        if (!mController.isLoaded()) {
            return builder.setNotReady().buildForSettings();
        }

        // ir, ir/menu/<gesture>, ir/custom, ir/custom/<code set>, ir/role/<role>,
        // ir/role/<role>/<type> and ir/role/<role>/<type>/<first code set of a brand>.
        List<String> path = sliceUri.getPathSegments();
        if (path.size() == 3 && path.get(1).equals("menu")) {
            int gesture;
            try {
                gesture = Integer.parseInt(path.get(2));
            } catch (NumberFormatException e) {
                return null;
            }
            if (gesture < 0 || gesture >= MenuButton.GESTURE_COUNT) {
                return null;
            }
            bindMenuGesture(context, builder, gesture);
            return builder.buildForSettings();
        }
        if (path.size() >= 2 && path.get(1).equals("custom")) {
            if (path.size() == 2) {
                for (long delay : DETECTION_DELAYS_MS) {
                    mBackground.schedule(() -> mController.findIrFiles(), delay,
                            TimeUnit.MILLISECONDS);
                }
                bindCustom(context, builder);
            } else {
                int index;
                try {
                    index = Integer.parseInt(path.get(2));
                } catch (NumberFormatException e) {
                    return null;
                }
                if (!mController.getCustomCodeSets().contains(index)) {
                    return null;
                }
                bindCustomDevice(context, builder, index);
            }
            return builder.buildForSettings();
        }
        if (path.size() < 3) {
            bindRoot(context, builder);
            return builder.buildForSettings();
        }
        int role;
        try {
            role = Integer.parseInt(path.get(2));
        } catch (NumberFormatException e) {
            return null;
        }
        if (role < 0 || role >= Roles.COUNT) {
            return null;
        }
        if (path.size() == 3) {
            for (long delay : DETECTION_DELAYS_MS) {
                mBackground.schedule(() -> mController.detectDevices(), delay,
                        TimeUnit.MILLISECONDS);
            }
            bindRole(context, builder, role);
        } else if (path.size() == 4) {
            bindBrands(context, builder, role, path.get(3));
        } else {
            int first;
            try {
                first = Integer.parseInt(path.get(4));
            } catch (NumberFormatException e) {
                return null;
            }
            if (first < 0 || first >= mController.getCodeSets().size()) {
                return null;
            }
            bindTrial(context, builder, role, first);
        }
        return builder.buildForSettings();
    }

    private void bindRoot(Context context, PreferenceSliceBuilder builder) {
        builder.addScreenTitle(statusTitle(context, context.getString(R.string.remote_ir_title)));

        boolean infrared = mController.isVolumeInfrared();
        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_VOLUME_CATEGORY)
                .setTitle(context.getString(R.string.volume_control_title)));
        builder.addPreference(new RowBuilder()
                .setKey(KEY_VOLUME_CEC)
                .setTitle(context.getString(R.string.volume_control_cec_title))
                .setInfoTitle(context.getString(R.string.volume_control_cec_title))
                .setInfoSummary(context.getString(R.string.volume_control_cec_summary))
                .setRadioGroup(KEY_VOLUME_CATEGORY)
                .addRadioButton(RemoteIrReceiver.volumeControlIntent(context, false), !infrared));
        builder.addPreference(new RowBuilder()
                .setKey(KEY_VOLUME_INFRARED)
                .setTitle(context.getString(R.string.volume_control_ir_title))
                .setInfoTitle(context.getString(R.string.volume_control_ir_title))
                .setInfoSummary(context.getString(R.string.volume_control_ir_summary))
                .setRadioGroup(KEY_VOLUME_CATEGORY)
                .addRadioButton(RemoteIrReceiver.volumeControlIntent(context, true), infrared));

        boolean powerInfrared = mController.isPowerInfrared();
        builder.addPreference(new RowBuilder()
                .setKey(KEY_POWER_INFRARED)
                .setTitle(context.getString(R.string.power_infrared_title))
                .setInfoTitle(context.getString(R.string.power_infrared_title))
                .setInfoSummary(context.getString(R.string.power_infrared_summary))
                .addSwitch(RemoteIrReceiver.powerControlIntent(context, !powerInfrared),
                        powerInfrared));

        List<CodeSet> sets = mController.getCodeSets();
        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_DEVICES_CATEGORY)
                .setTitle(context.getString(R.string.devices_category_title)));
        for (int role = 0; role < Roles.COUNT; role++) {
            int selected = mController.getCodeSet(role);
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_ROLE_PREFIX + role)
                    .setTitle(roleLabel(context, role))
                    .setSubtitle(selected >= 0
                            ? describe(context, sets.get(selected))
                            : context.getString(R.string.device_none))
                    .setTargetSliceUri(roleUri(role).toString()));
        }

        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_MENU_CATEGORY)
                .setTitle(context.getString(R.string.menu_button_category)));
        for (int gesture = 0; gesture < MenuButton.GESTURE_COUNT; gesture++) {
            String action = mController.getMenuAction(gesture);
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_MENU_PREFIX + gesture)
                    .setTitle(gestureLabel(context, gesture))
                    .setSubtitle(menuActionLabel(context, action))
                    .setTargetSliceUri(Uri.withAppendedPath(RemoteIrController.ROOT_SLICE_URI,
                            "menu/" + gesture).toString()));
        }
    }

    /** The page to choose what a gesture of the menu button does. */
    private void bindMenuGesture(Context context, PreferenceSliceBuilder builder, int gesture) {
        builder.addScreenTitle(new RowBuilder()
                .setTitle(gestureLabel(context, gesture))
                .setSubtitle(context.getString(R.string.menu_button_summary)));
        String selected = mController.getMenuAction(gesture);
        for (int i = 0; i < MenuButton.ACTIONS.length; i++) {
            String action = MenuButton.ACTIONS[i];
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_MENU_ACTION_PREFIX + i)
                    .setTitle(menuActionLabel(context, action))
                    .setSubtitle(menuActionSummary(context, action))
                    .setRadioGroup(KEY_CHOICE_GROUP)
                    .addRadioButton(RemoteIrReceiver.menuActionIntent(context, gesture, i),
                            action.equals(selected)));
        }
    }

    private static String gestureLabel(Context context, int gesture) {
        switch (gesture) {
            case MenuButton.GESTURE_LONG_PRESS:
                return context.getString(R.string.menu_gesture_long_press);
            case MenuButton.GESTURE_DOUBLE_PRESS:
                return context.getString(R.string.menu_gesture_double_press);
            default:
                return context.getString(R.string.menu_gesture_press);
        }
    }

    private static String menuActionLabel(Context context, String action) {
        switch (action) {
            case MenuButton.ACTION_INPUT:
                return context.getString(R.string.menu_action_input);
            case MenuButton.ACTION_MUTE:
                return context.getString(R.string.menu_action_mute);
            default:
                return context.getString(R.string.menu_action_default);
        }
    }

    private String menuActionSummary(Context context, String action) {
        switch (action) {
            case MenuButton.ACTION_INPUT:
                return context.getString(
                        mController.getCodeSet(Roles.INPUT) >= 0
                                ? R.string.menu_action_input_summary
                                : R.string.menu_action_input_missing);
            case MenuButton.ACTION_MUTE:
                return context.getString(R.string.menu_action_mute_summary);
            default:
                return context.getString(R.string.menu_action_default_summary);
        }
    }

    /** The page to choose the device of a role: none, one found on HDMI, or by type and brand. */
    private void bindRole(Context context, PreferenceSliceBuilder builder, int role) {
        builder.addScreenTitle(statusTitle(context, roleLabel(context, role)));

        List<CodeSet> sets = mController.getCodeSets();
        int selected = mController.getCodeSet(role);
        if (selected >= 0) {
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_TEST)
                    .setTitle(context.getString(R.string.test_title))
                    .setSubtitle(testSummary(context, role))
                    .setPendingIntent(RemoteIrReceiver.testIntent(context, role)));
        }
        builder.addPreference(new RowBuilder()
                .setKey(KEY_NONE)
                .setTitle(context.getString(R.string.device_none))
                .setRadioGroup(KEY_CHOICE_GROUP)
                .addRadioButton(RemoteIrReceiver.selectDeviceIntent(context, role, -1),
                        selected < 0));

        boolean anyDetected = false;
        for (HdmiDevices.Detected device : mController.getDetectedDevices()) {
            if (!Roles.supports(sets.get(device.codeSet), role)) {
                continue;
            }
            if (!anyDetected) {
                anyDetected = true;
                builder.addPreferenceCategory(new RowBuilder()
                        .setKey(KEY_DETECTED_CATEGORY)
                        .setTitle(context.getString(R.string.detected_category_title)));
            }
            CodeSet set = sets.get(device.codeSet);
            RowBuilder row = new RowBuilder()
                    .setKey(KEY_DETECTED_PREFIX + device.codeSet)
                    .setTitle(describe(context, set))
                    .setSubtitle(device.name.isEmpty()
                            ? context.getString(R.string.detected_summary)
                            : device.name)
                    .setInfoTitle(describe(context, set))
                    .setInfoSummary(details(context, role, set));
            builder.addPreference(row
                    .setRadioGroup(KEY_CHOICE_GROUP)
                    .addRadioButton(
                            RemoteIrReceiver.selectDeviceIntent(context, role, device.codeSet),
                            device.codeSet == selected));
        }

        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_TYPES_CATEGORY)
                .setTitle(context.getString(R.string.types_category_title)));
        for (String type : TYPES) {
            if (!hasCodeSet(sets, role, type)) {
                continue;
            }
            RowBuilder row = new RowBuilder()
                    .setKey(KEY_TYPE_PREFIX + type)
                    .setTitle(typeLabel(context, type))
                    .setTargetSliceUri(Uri.withAppendedPath(roleUri(role), type).toString());
            if (selected >= 0 && sets.get(selected).type.equals(type)) {
                row.setSubtitle(sets.get(selected).brand);
            }
            builder.addPreference(row);
        }

        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_CUSTOM_CATEGORY)
                .setTitle(context.getString(R.string.custom_category_title)));
        for (int index : mController.getCustomCodeSets()) {
            CodeSet set = sets.get(index);
            if (!Roles.supports(set, role)) {
                continue;
            }
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_CUSTOM_PREFIX + index)
                    .setTitle(set.brand)
                    .setInfoTitle(set.brand)
                    .setInfoSummary(details(context, role, set))
                    .setRadioGroup(KEY_CHOICE_GROUP)
                    .addRadioButton(RemoteIrReceiver.selectDeviceIntent(context, role, index),
                            index == selected));
        }
        builder.addPreference(new RowBuilder()
                .setKey(KEY_ADD)
                .setTitle(context.getString(R.string.custom_add_title))
                .setSubtitle(context.getString(R.string.custom_add_summary))
                .setTargetSliceUri(CUSTOM_SLICE_URI.toString()));
    }

    /**
     * The page to add codes of the user: the .ir files found, to import, and the devices already
     * added, to look at or delete.
     */
    private void bindCustom(Context context, PreferenceSliceBuilder builder) {
        RowBuilder title = statusTitle(context, context.getString(R.string.custom_category_title));
        String imported = mController.getImportedName();
        if (!mController.isBusy() && !mController.isRemoteUnreachable()) {
            if (imported == null) {
                title.setSubtitle(context.getString(R.string.custom_files_hint));
            } else if (mController.isImportFailed()) {
                title.setSubtitle(context.getString(R.string.custom_import_failed, imported));
            } else {
                title.setSubtitle(context.getString(R.string.custom_imported, imported));
            }
        }
        builder.addScreenTitle(title);

        builder.addPreference(new RowBuilder()
                .setKey(KEY_MANUAL)
                .setTitle(context.getString(R.string.manual_add_title))
                .setSubtitle(context.getString(R.string.manual_add_summary))
                .setPendingIntent(PendingIntent.getActivity(context, 0,
                        new Intent(context, CustomCodesActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)));

        builder.addPreferenceCategory(new RowBuilder()
                .setKey(KEY_FILES_CATEGORY)
                .setTitle(context.getString(R.string.custom_files_category)));
        List<IrFileFinder.IrFile> files = mController.getIrFiles();
        if (files.isEmpty()) {
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_NO_FILE)
                    .setTitle(context.getString(R.string.custom_files_none))
                    .setSubtitle(context.getString(R.string.custom_files_hint))
                    .setSelectable(false));
        }
        for (int i = 0; i < files.size(); i++) {
            IrFileFinder.IrFile file = files.get(i);
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_FILE_PREFIX + i)
                    .setTitle(file.file.getName())
                    .setSubtitle(context.getString(file.onUsbDrive
                            ? R.string.custom_location_usb
                            : R.string.custom_location_downloads))
                    .setPendingIntent(RemoteIrReceiver.importIntent(context, i,
                            file.file.getPath())));
        }

        List<CodeSet> sets = mController.getCodeSets();
        List<Integer> custom = mController.getCustomCodeSets();
        if (!custom.isEmpty()) {
            builder.addPreferenceCategory(new RowBuilder()
                    .setKey(KEY_CUSTOM_CATEGORY)
                    .setTitle(context.getString(R.string.custom_devices_category)));
        }
        for (int index : custom) {
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_CUSTOM_PREFIX + index)
                    .setTitle(sets.get(index).brand)
                    .setSubtitle(functions(context, sets.get(index)))
                    .setTargetSliceUri(Uri.withAppendedPath(CUSTOM_SLICE_URI,
                            String.valueOf(index)).toString()));
        }
    }

    /** The page of a device of the user, to delete it. */
    private void bindCustomDevice(Context context, PreferenceSliceBuilder builder, int index) {
        CodeSet set = mController.getCodeSets().get(index);
        builder.addScreenTitle(statusTitle(context, set.brand)
                .setSubtitle(functions(context, set)));
        builder.addPreference(new RowBuilder()
                .setKey(KEY_DELETE)
                .setTitle(context.getString(R.string.custom_delete_title))
                .setPendingIntent(RemoteIrReceiver.deleteIntent(context, index)));
    }

    /**
     * The brands of one type of device that have the codes a role needs. A brand with a single set
     * of codes is chosen right here; one with several leads to a page to try them.
     */
    private void bindBrands(Context context, PreferenceSliceBuilder builder, int role,
            String type) {
        builder.addScreenTitle(statusTitle(context, typeLabel(context, type)));

        List<CodeSet> sets = mController.getCodeSets();
        int selected = mController.getCodeSet(role);
        for (int i = 0; i < sets.size(); i++) {
            CodeSet set = sets.get(i);
            if (!set.type.equals(type) || !Roles.supports(set, role)
                    || brandSets(sets, role, i).get(0) != i) {
                continue;
            }
            List<Integer> brandSets = brandSets(sets, role, i);
            if (brandSets.size() == 1) {
                builder.addPreference(new RowBuilder()
                        .setKey(KEY_CODE_SET_PREFIX + i)
                        .setTitle(set.brand)
                        .setInfoTitle(set.brand)
                        .setInfoSummary(details(context, role, set))
                        .setRadioGroup(KEY_CODE_SET_GROUP)
                        .addRadioButton(RemoteIrReceiver.selectDeviceIntent(context, role, i),
                                i == selected));
                continue;
            }
            int selectedRank = brandSets.indexOf(selected) + 1;
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_BRAND_PREFIX + i)
                    .setTitle(set.brand)
                    .setSubtitle(selectedRank > 0
                            ? context.getString(R.string.code_set_title, set.brand, selectedRank)
                            : context.getString(R.string.several_sets_summary))
                    .setTargetSliceUri(Uri.withAppendedPath(Uri.withAppendedPath(roleUri(role),
                            type), String.valueOf(i)).toString()));
        }
    }

    /**
     * The page to try the sets of codes of a brand one after the other, and keep the one the
     * device responds to.
     */
    private void bindTrial(Context context, PreferenceSliceBuilder builder, int role, int first) {
        List<CodeSet> sets = mController.getCodeSets();
        List<Integer> brandSets = brandSets(sets, role, first);
        int selected = mController.getCodeSet(role);
        int triedSet = mController.getTriedCodeSet(role);
        int tried = brandSets.indexOf(triedSet) + 1;
        // While another set is being tried, the remote no longer holds the chosen one: leave every
        // "use" row unchecked, as checking a row that already is does nothing.
        boolean showSelected = triedSet < 0 || triedSet == selected;

        RowBuilder title = statusTitle(context, sets.get(first).brand);
        if (!mController.isBusy() && !mController.isRemoteUnreachable()) {
            title.setSubtitle(tried > 0
                    ? context.getString(R.string.trial_sent, tried)
                    : context.getString(R.string.trial_intro));
        }
        builder.addScreenTitle(title);

        for (int rank = 1; rank <= brandSets.size(); rank++) {
            int index = brandSets.get(rank - 1);
            String details = details(context, role, sets.get(index));
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_TRY_PREFIX + index)
                    .setTitle(context.getString(R.string.try_title, rank))
                    .setSubtitle(testSummary(context, role))
                    .setPendingIntent(RemoteIrReceiver.tryIntent(context, role, index)));
            builder.addPreference(new RowBuilder()
                    .setKey(KEY_USE_PREFIX + index)
                    .setTitle(context.getString(R.string.use_title, rank))
                    .setInfoTitle(context.getString(R.string.code_set_title,
                            sets.get(index).brand, rank))
                    .setInfoSummary(details)
                    .setRadioGroup(KEY_CODE_SET_GROUP)
                    .addRadioButton(RemoteIrReceiver.selectDeviceIntent(context, role, index),
                            showSelected && index == selected));
        }
    }

    /** @return the sets of codes of the brand and type of a set that suit a role, in order */
    private static List<Integer> brandSets(List<CodeSet> sets, int role, int index) {
        CodeSet set = sets.get(index);
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < sets.size(); i++) {
            CodeSet other = sets.get(i);
            if (other.type.equals(set.type) && other.brand.equals(set.brand)
                    && Roles.supports(other, role)) {
                result.add(i);
            }
        }
        return result;
    }

    /** @return what the user should see when the test signals of a role are sent */
    private static String testSummary(Context context, int role) {
        switch (role) {
            case Roles.VOLUME:
                return context.getString(R.string.test_volume_summary);
            case Roles.POWER:
            case Roles.SECOND_POWER:
                return context.getString(R.string.test_power_summary);
            default:
                return context.getString(R.string.test_input_summary);
        }
    }

    private static boolean hasCodeSet(List<CodeSet> sets, int role, String type) {
        for (CodeSet set : sets) {
            if (set.type.equals(type) && Roles.supports(set, role)) {
                return true;
            }
        }
        return false;
    }

    private static Uri roleUri(int role) {
        return Uri.withAppendedPath(ROLE_SLICE_URI, String.valueOf(role));
    }

    private static String roleLabel(Context context, int role) {
        switch (role) {
            case Roles.VOLUME:
                return context.getString(R.string.function_volume);
            case Roles.POWER:
                return context.getString(R.string.function_power);
            case Roles.SECOND_POWER:
                return context.getString(R.string.second_power_title);
            default:
                return context.getString(R.string.function_input);
        }
    }

    /** A page title, with what the user should know about the remote right now under it. */
    private RowBuilder statusTitle(Context context, String title) {
        RowBuilder row = new RowBuilder().setTitle(title);
        if (mController.isBusy()) {
            row.setSubtitle(context.getString(R.string.remote_ir_sending));
        } else if (mController.isRemoteUnreachable()) {
            row.setSubtitle(context.getString(R.string.remote_ir_unreachable));
        }
        return row;
    }

    private static String describe(Context context, CodeSet set) {
        return set.brand + " · " + typeLabel(context, set.type);
    }

    private static String typeLabel(Context context, String type) {
        switch (type) {
            case IrCodeLibrary.TYPE_TV:
                return context.getString(R.string.device_type_tv);
            case IrCodeLibrary.TYPE_RECEIVER:
                return context.getString(R.string.device_type_receiver);
            case IrCodeLibrary.TYPE_SOUNDBAR:
                return context.getString(R.string.device_type_soundbar);
            case IrCodeLibrary.TYPE_PROJECTOR:
                return context.getString(R.string.device_type_projector);
            case CustomCodes.TYPE:
                return context.getString(R.string.device_type_custom);
            default:
                return type;
        }
    }

    /**
     * @return what a code set covers, and for the power roles a word on a device with a single
     *         on/off code
     */
    private static String details(Context context, int role, CodeSet set) {
        String functions = functions(context, set);
        boolean powerRole = role == Roles.POWER
                || role == Roles.SECOND_POWER;
        if (powerRole && Roles.hasOnlyPowerToggle(set)) {
            return functions + "\n\n" + context.getString(R.string.power_toggle_summary);
        }
        return functions;
    }

    /** @return the functions a code set covers, as a sentence-like list */
    private static String functions(Context context, CodeSet set) {
        List<String> names = new ArrayList<>();
        if (Roles.supports(set, Roles.POWER)) {
            names.add(context.getString(R.string.function_power));
        }
        if (set.hasSlot(RemoteCodeTable.SLOT_VOLUME_UP)) {
            names.add(context.getString(R.string.function_volume));
        }
        if (set.hasSlot(RemoteCodeTable.SLOT_MUTE)) {
            names.add(context.getString(R.string.function_mute));
        }
        if (set.hasSlot(RemoteCodeTable.SLOT_INPUT)) {
            names.add(context.getString(R.string.function_input));
        }
        return ListFormatter.getInstance(
                context.getResources().getConfiguration().getLocales().get(0)).format(names);
    }
}
