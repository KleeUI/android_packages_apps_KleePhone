/*
 * Copyright (C) 2026 The KleeUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.kleeui.phone;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.Contacts;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import android.text.TextUtils;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class PhoneData {
    private static final String[] CONTACT_COLUMNS = {
            Contacts._ID, Contacts.DISPLAY_NAME_PRIMARY, Contacts.LOOKUP_KEY,
            Contacts.PHOTO_THUMBNAIL_URI, Contacts.STARRED
    };
    private static final String[] NUMBER_COLUMNS = {
            Phone.CONTACT_ID, Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.TYPE, Phone.LABEL
    };
    private static final String[] CALL_COLUMNS = {
            Calls._ID, Calls.NUMBER, Calls.DATE, Calls.DURATION, Calls.TYPE,
            Calls.NUMBER_PRESENTATION, Calls.CACHED_NAME, Calls.CACHED_FORMATTED_NUMBER,
            Calls.CACHED_NORMALIZED_NUMBER, Calls.CACHED_NUMBER_TYPE, Calls.CACHED_NUMBER_LABEL,
            Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.PHONE_ACCOUNT_ID, Calls.COUNTRY_ISO
    };
    private static final String CALL_ORDER = Calls.DATE + " DESC, " + Calls._ID + " DESC";
    private static final int RECENTS_LIMIT = 500;

    private PhoneData() {}

    static List<Contact> loadContacts(Context context) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) return List.of();

        ContentResolver resolver = context.getContentResolver();
        Map<Long, List<PhoneNumber>> numbersByContact = new LinkedHashMap<>();
        List<Contact> contacts = new ArrayList<>();
        String country = countryIso(context);
        try (Cursor cursor = resolver.query(Phone.CONTENT_URI, NUMBER_COLUMNS, null, null,
                Phone.IS_SUPER_PRIMARY + " DESC, " + Phone.IS_PRIMARY + " DESC, " + Phone._ID)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String number = value(cursor, 1);
                    if (number.isEmpty()) continue;
                    List<PhoneNumber> numbers = numbersByContact.computeIfAbsent(cursor.getLong(0),
                            key -> new ArrayList<>());
                    String key = numberKey(number, value(cursor, 2), country);
                    if (numbers.stream().anyMatch(existing -> existing.key.equals(key))) continue;
                    String label = typeLabel(context.getResources(), cursor.getInt(3), value(cursor, 4));
                    numbers.add(new PhoneNumber(number, formatNumber(number, "", country), label, key));
                }
            }
        } catch (SecurityException permissionRevoked) {
            return List.of();
        }

        try (Cursor cursor = resolver.query(Contacts.CONTENT_URI, CONTACT_COLUMNS, null, null,
                Contacts.SORT_KEY_PRIMARY + " COLLATE LOCALIZED, " + Contacts._ID)) {
            if (cursor == null) return List.of();
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                Uri lookup = Contacts.getLookupUri(id, value(cursor, 2));
                Uri contactUri = lookup == null ? ContentUris.withAppendedId(Contacts.CONTENT_URI, id) : lookup;
                String photo = value(cursor, 3);
                contacts.add(new Contact(id, value(cursor, 1), contactUri,
                        photo.isEmpty() ? null : Uri.parse(photo),
                        numbersByContact.getOrDefault(id, List.of()), country, cursor.getInt(4) != 0));
            }
        } catch (SecurityException permissionRevoked) {
            return List.of();
        }
        return Collections.unmodifiableList(contacts);
    }

    static boolean setStarred(Context context, Contact contact, boolean starred) {
        if (context.checkSelfPermission(Manifest.permission.WRITE_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) return false;

        ContentValues values = new ContentValues(1);
        values.put(Contacts.STARRED, starred ? 1 : 0);
        try {
            return context.getContentResolver().update(contact.lookupUri, values, null, null) > 0;
        } catch (SecurityException permissionRevoked) {
            return false;
        }
    }

    static List<Recent> loadRecents(Context context) {
        Uri uri = Calls.CONTENT_URI.buildUpon()
                .appendQueryParameter(Calls.LIMIT_PARAM_KEY, Integer.toString(RECENTS_LIMIT))
                .build();
        return readCalls(context, uri, RECENTS_LIMIT);
    }

    static List<Recent> loadHistory(Context context, String number) {
        if (!canDial(number, Calls.PRESENTATION_ALLOWED)) return List.of();
        Uri uri = Calls.CONTENT_FILTER_URI.buildUpon().appendPath(number).build();
        return readCalls(context, uri, Integer.MAX_VALUE);
    }

    private static List<Recent> readCalls(Context context, Uri uri, int limit) {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) return List.of();

        List<Recent> calls = new ArrayList<>();
        String fallbackCountry = countryIso(context);
        try (Cursor cursor = context.getContentResolver().query(uri, CALL_COLUMNS, null, null,
                CALL_ORDER)) {
            if (cursor == null) return List.of();
            while (calls.size() < limit && cursor.moveToNext()) {
                int presentation = cursor.getInt(5);
                String number = value(cursor, 1);
                boolean canDial = canDial(number, presentation);
                String country = value(cursor, 13);
                if (country.isEmpty()) country = fallbackCountry;
                String label = canDial && !cursor.isNull(9)
                        ? typeLabel(context.getResources(), cursor.getInt(9), value(cursor, 10)) : "";
                calls.add(new Recent(cursor.getLong(0), cursor.getLong(2), cursor.getLong(3),
                        cursor.getInt(4), presentation, canDial ? value(cursor, 6) : "",
                        canDial ? number : "",
                        canDial ? formatNumber(number, value(cursor, 7), country) : "", label,
                        canDial ? numberKey(number, value(cursor, 8), country) : "",
                        value(cursor, 11), value(cursor, 12)));
            }
        } catch (SecurityException permissionRevoked) {
            return List.of();
        }
        return Collections.unmodifiableList(calls);
    }

    static Contact findContact(List<Contact> contacts, String number) {
        if (TextUtils.isEmpty(number) || contacts.isEmpty()) return null;
        String key = numberKey(number, "", contacts.get(0).country);
        for (Contact contact : contacts) {
            for (PhoneNumber candidate : contact.numbers) {
                if (candidate.key.equals(key)) return contact;
            }
        }
        return null;
    }

    static List<RecentGroup> groupRecents(List<Recent> calls, boolean missedOnly) {
        List<RecentGroup> groups = new ArrayList<>();
        List<Recent> current = new ArrayList<>();
        ZoneId timeZone = ZoneId.systemDefault();
        for (Recent call : calls) {
            if (missedOnly && !call.isMissed()) continue;
            if (!current.isEmpty() && !sameGroup(current.get(0), call, timeZone)) {
                groups.add(new RecentGroup(current));
                current = new ArrayList<>();
            }
            current.add(call);
        }
        if (!current.isEmpty()) groups.add(new RecentGroup(current));
        return Collections.unmodifiableList(groups);
    }

    private static boolean sameGroup(Recent first, Recent call, ZoneId timeZone) {
        return !first.key.isEmpty() && first.key.equals(call.key)
                && first.isMissed() == call.isMissed()
                && first.accountId.equals(call.accountId)
                && first.accountComponent.equals(call.accountComponent)
                && Instant.ofEpochMilli(first.date).atZone(timeZone).toLocalDate().equals(
                        Instant.ofEpochMilli(call.date).atZone(timeZone).toLocalDate());
    }

    private static String countryIso(Context context) {
        TelephonyManager telephony = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
                ? context.getSystemService(TelephonyManager.class) : null;
        String country = telephony == null ? "" : telephony.getNetworkCountryIso();
        if (TextUtils.isEmpty(country) && telephony != null) country = telephony.getSimCountryIso();
        if (TextUtils.isEmpty(country)) {
            country = context.getResources().getConfiguration().getLocales().get(0).getCountry();
        }
        return country.toUpperCase(Locale.ROOT);
    }

    private static String formatNumber(String number, String cached, String country) {
        if (!cached.isEmpty()) return cached;
        if (country.isEmpty() || number.indexOf('@') >= 0) return number;
        String formatted = PhoneNumberUtils.formatNumber(number, country);
        return formatted == null ? number : formatted;
    }

    private static String numberKey(String number, String normalized, String country) {
        if (number.indexOf('@') >= 0) return number;
        String dialable = PhoneNumberUtils.stripSeparators(number);
        if (dialable.indexOf('*') >= 0 || dialable.indexOf('#') >= 0
                || dialable.indexOf(',') >= 0 || dialable.indexOf(';') >= 0) return dialable;
        if (!normalized.isEmpty() && normalized.charAt(0) == '+') return normalized;
        if (!country.isEmpty()) {
            String international = PhoneNumberUtils.formatNumberToE164(number,
                    country.toUpperCase(Locale.ROOT));
            if (international != null) return international;
        }
        String digits = PhoneNumberUtils.normalizeNumber(number);
        return digits.isEmpty() ? number : digits;
    }

    private static boolean canDial(String number, int presentation) {
        return presentation == Calls.PRESENTATION_ALLOWED && !TextUtils.isEmpty(number)
                && !number.equals("-1") && !number.equals("-2") && !number.equals("-3");
    }

    private static String typeLabel(Resources resources, int type, String custom) {
        if (type == Phone.TYPE_CUSTOM && custom.isEmpty()) return "";
        return Phone.getTypeLabel(resources, type, custom).toString();
    }

    private static String value(Cursor cursor, int column) {
        String value = cursor.getString(column);
        return value == null ? "" : value;
    }

    static final class Contact {
        final long id;
        final String name;
        final String number;
        final String label;
        final Uri lookupUri;
        final Uri photoUri;
        final List<PhoneNumber> numbers;
        final boolean starred;
        private final String country;

        private Contact(long id, String name, Uri lookupUri, Uri photoUri, List<PhoneNumber> numbers,
                String country, boolean starred) {
            this.id = id;
            this.number = numbers.isEmpty() ? "" : numbers.get(0).number;
            this.label = numbers.isEmpty() ? "" : numbers.get(0).label;
            this.name = name.isEmpty() ? number : name;
            this.lookupUri = lookupUri;
            this.photoUri = photoUri;
            this.numbers = Collections.unmodifiableList(numbers);
            this.country = country;
            this.starred = starred;
        }
    }

    static final class PhoneNumber {
        final String number;
        final String formattedNumber;
        final String label;
        private final String key;

        private PhoneNumber(String number, String formattedNumber, String label, String key) {
            this.number = number;
            this.formattedNumber = formattedNumber;
            this.label = label;
            this.key = key;
        }
    }

    static final class Recent {
        final long id;
        final long date;
        final long duration;
        final int type;
        final int presentation;
        final String name;
        final String number;
        final String formattedNumber;
        final String label;
        private final String key;
        private final String accountComponent;
        private final String accountId;

        private Recent(long id, long date, long duration, int type, int presentation, String name,
                String number, String formattedNumber, String label, String key,
                String accountComponent, String accountId) {
            this.id = id;
            this.date = date;
            this.duration = duration;
            this.type = type;
            this.presentation = presentation;
            this.name = name;
            this.number = number;
            this.formattedNumber = formattedNumber;
            this.label = label;
            this.key = key;
            this.accountComponent = accountComponent;
            this.accountId = accountId;
        }

        boolean isMissed() {
            return type == Calls.MISSED_TYPE;
        }

        boolean canDial() {
            return PhoneData.canDial(number, presentation);
        }
    }

    static final class RecentGroup {
        final Recent latest;
        final List<Recent> calls;

        private RecentGroup(List<Recent> calls) {
            latest = calls.get(0);
            this.calls = Collections.unmodifiableList(calls);
        }
    }
}
