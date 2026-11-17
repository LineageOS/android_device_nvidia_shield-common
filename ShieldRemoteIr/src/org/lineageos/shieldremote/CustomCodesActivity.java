/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Toast;

import androidx.fragment.app.FragmentActivity;
import androidx.leanback.app.GuidedStepSupportFragment;
import androidx.leanback.widget.GuidanceStylist.Guidance;
import androidx.leanback.widget.GuidedAction;

import org.lineageos.shieldremote.ir.CustomCodes;
import org.lineageos.shieldremote.ir.RemoteCodeTable;

import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Lets the user enter the codes of a device that is not in the list, as found in a Flipper IR
 * file or elsewhere: a protocol, an address, and the command of each function.
 */
public class CustomCodesActivity extends FragmentActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            GuidedStepSupportFragment.addAsRoot(this, new FormFragment(), android.R.id.content);
        }
    }

    /** The form, one row for each value, then a button to save it. */
    public static class FormFragment extends GuidedStepSupportFragment {
        private static final long ID_NAME = 1;
        private static final long ID_PROTOCOL = 2;
        private static final long ID_ADDRESS = 3;
        private static final long ID_SAVE = 4;
        private static final long ID_CANCEL = 5;
        /** Function rows have this id plus their slot of {@link RemoteCodeTable}. */
        private static final long ID_FIRST_FUNCTION = 100;
        /** Protocol choices have this id plus their place in {@link #PROTOCOLS}. */
        private static final long ID_FIRST_PROTOCOL = 1000;
        private static final int PROTOCOL_GROUP = 1;

        /** The protocols, with the name a Flipper IR file gives them. */
        private static final String[] PROTOCOLS = {
            "NEC", "NECext", "NEC42", "Samsung32", "RC5", "RC5X", "RC6", "SIRC", "SIRC15", "SIRC20",
            "Kaseikyo", "Pioneer", "RCA", "JVC", "Sharp", "Denon",
        };

        /** The functions, in the order of the form, with the name of their row. */
        private static final int[][] FUNCTIONS = {
            {RemoteCodeTable.SLOT_POWER_TOGGLE, R.string.manual_power_toggle},
            {RemoteCodeTable.SLOT_POWER_ON, R.string.manual_power_on},
            {RemoteCodeTable.SLOT_POWER_OFF, R.string.manual_power_off},
            {RemoteCodeTable.SLOT_VOLUME_UP, R.string.manual_volume_up},
            {RemoteCodeTable.SLOT_VOLUME_DOWN, R.string.manual_volume_down},
            {RemoteCodeTable.SLOT_MUTE, R.string.function_mute},
            {RemoteCodeTable.SLOT_INPUT, R.string.function_input},
        };

        private static final int HEX_INPUT = InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;

        private String mProtocol = PROTOCOLS[0];

        @Override
        public Guidance onCreateGuidance(Bundle savedInstanceState) {
            return new Guidance(getString(R.string.manual_add_title),
                    getString(R.string.manual_guidance), null, null);
        }

        @Override
        public void onCreateActions(List<GuidedAction> actions, Bundle savedInstanceState) {
            Context context = requireContext();
            actions.add(new GuidedAction.Builder(context)
                    .id(ID_NAME)
                    .title(R.string.manual_name_title)
                    .description(R.string.manual_name_default)
                    .editDescription(R.string.manual_name_default)
                    .descriptionEditable(true)
                    .descriptionEditInputType(InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_FLAG_CAP_WORDS)
                    .build());

            List<GuidedAction> protocols = new ArrayList<>();
            for (int i = 0; i < PROTOCOLS.length; i++) {
                protocols.add(new GuidedAction.Builder(context)
                        .id(ID_FIRST_PROTOCOL + i)
                        .title(PROTOCOLS[i])
                        .checkSetId(PROTOCOL_GROUP)
                        .checked(i == 0)
                        .build());
            }
            actions.add(new GuidedAction.Builder(context)
                    .id(ID_PROTOCOL)
                    .title(R.string.manual_protocol_title)
                    .description(mProtocol)
                    .subActions(protocols)
                    .build());

            actions.add(hexRow(context, ID_ADDRESS, R.string.manual_address_title));
            for (int[] function : FUNCTIONS) {
                actions.add(hexRow(context, ID_FIRST_FUNCTION + function[0], function[1]));
            }
        }

        private static GuidedAction hexRow(Context context, long id, int title) {
            return new GuidedAction.Builder(context)
                    .id(id)
                    .title(title)
                    .description(R.string.manual_not_set)
                    .editDescription("")
                    .descriptionEditable(true)
                    .descriptionEditInputType(HEX_INPUT)
                    .build();
        }

        @Override
        public void onCreateButtonActions(List<GuidedAction> actions, Bundle savedInstanceState) {
            Context context = requireContext();
            actions.add(new GuidedAction.Builder(context)
                    .id(ID_SAVE)
                    .title(R.string.manual_save)
                    .build());
            actions.add(new GuidedAction.Builder(context)
                    .id(ID_CANCEL)
                    .title(android.R.string.cancel)
                    .build());
        }

        @Override
        public boolean onSubGuidedActionClicked(GuidedAction action) {
            int index = (int) (action.getId() - ID_FIRST_PROTOCOL);
            if (index >= 0 && index < PROTOCOLS.length) {
                mProtocol = PROTOCOLS[index];
                GuidedAction protocol = findActionById(ID_PROTOCOL);
                protocol.setDescription(mProtocol);
                notifyActionChanged(findActionPositionById(ID_PROTOCOL));
            }
            return true;
        }

        @Override
        public long onGuidedActionEditedAndProceed(GuidedAction action) {
            CharSequence typed = action.getEditDescription();
            String text = typed != null ? typed.toString().trim() : "";
            if (text.isEmpty()) {
                text = getString(action.getId() == ID_NAME
                        ? R.string.manual_name_default : R.string.manual_not_set);
            }
            action.setDescription(text);
            notifyActionChanged(findActionPositionById(action.getId()));
            return GuidedAction.ACTION_ID_NEXT;
        }

        @Override
        public void onGuidedActionClicked(GuidedAction action) {
            if (action.getId() == ID_CANCEL) {
                requireActivity().finish();
            } else if (action.getId() == ID_SAVE) {
                save();
            }
        }

        private void save() {
            long address = CustomCodes.parseHex(value(ID_ADDRESS));
            if (address < 0) {
                complain(getString(R.string.manual_error_address));
                return;
            }
            SortedMap<Integer, byte[]> codes = new TreeMap<>();
            for (int[] function : FUNCTIONS) {
                String text = value(ID_FIRST_FUNCTION + function[0]);
                if (text.isEmpty()) {
                    continue;
                }
                long command = CustomCodes.parseHex(text);
                if (command < 0) {
                    complain(getString(R.string.manual_error_command, getString(function[1])));
                    return;
                }
                RemoteCodeTable.put(codes, function[0], mProtocol, (int) address, (int) command);
            }
            if (codes.isEmpty()) {
                complain(getString(R.string.manual_error_empty));
                return;
            }
            String name = CustomCodes.cleanName(value(ID_NAME));
            if (name.isEmpty()) {
                name = getString(R.string.manual_name_default);
            }
            RemoteIrController ir = RemoteIrController.get(requireContext());
            String finalName = name;
            ir.run(() -> ir.addCustomCodeSet(finalName, codes));
            requireActivity().finish();
        }

        private String value(long id) {
            CharSequence text = findActionById(id).getEditDescription();
            return text != null ? text.toString().trim() : "";
        }

        private void complain(String message) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
        }
    }
}
