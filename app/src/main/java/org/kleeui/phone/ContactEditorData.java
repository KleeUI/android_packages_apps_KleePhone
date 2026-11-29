/*
 * Copyright (C) 2026 The KleeUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.kleeui.phone;

import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.OperationApplicationException;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.RemoteException;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Im;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.Relation;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.Profile;
import android.provider.ContactsContract.RawContacts;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class ContactEditorData {
    private static final Uri PROFILE_DATA = Profile.CONTENT_URI.buildUpon().appendPath("data").build();
    private static final String[] DATA_COLUMNS = {
            Data._ID, Data.RAW_CONTACT_ID, Data.DATA_VERSION, Data.MIMETYPE, Data.DATA1,
            Data.DATA2, Data.DATA3, Data.DATA4, Data.DATA5, Data.DATA6
    };
    private static final String[] PROFILE_COLUMNS = {Profile.PHOTO_THUMBNAIL_URI, Profile.PHOTO_ID,
            Profile.CUSTOM_RINGTONE};
    private static final String[] RAW_COLUMNS = {RawContacts._ID, RawContacts.ACCOUNT_NAME,
            RawContacts.ACCOUNT_TYPE, RawContacts.DATA_SET};
    private static final String[] GROUP_COLUMNS = {Groups._ID, Groups.TITLE, Groups.ACCOUNT_NAME,
            Groups.ACCOUNT_TYPE, Groups.DATA_SET};

    private ContactEditorData() {}

    static Draft load(Context context, boolean profile) {
        Account local = localAccount(context);
        Draft draft = new Draft(profile, local, profile ? List.of() : loadGroups(context, local));
        if (profile) readProfile(context, draft);
        return draft;
    }

    private static Account localAccount(Context context) {
        String name = RawContacts.getLocalAccountName(context);
        String type = RawContacts.getLocalAccountType(context);
        return clean(name).isEmpty() || clean(type).isEmpty()
                ? new Account(null, null, null) : new Account(name, type, null);
    }

    private static List<Group> loadGroups(Context context, Account local) {
        List<Group> groups = new ArrayList<>();
        String selection = Groups.DELETED + "=0 AND " + Groups.GROUP_IS_READ_ONLY + "=0 AND "
                + Groups.AUTO_ADD + "=0 AND " + Groups.FAVORITES + "=0";
        try (Cursor cursor = context.getContentResolver().query(Groups.CONTENT_URI, GROUP_COLUMNS,
                selection, null, Groups.TITLE + " COLLATE LOCALIZED")) {
            if (cursor == null) return groups;
            while (cursor.moveToNext()) {
                if (local.matches(cursor, 2)) groups.add(new Group(cursor.getLong(0), string(cursor, 1)));
            }
        }
        return groups;
    }

    private static void readProfile(Context context, Draft draft) {
        ContentResolver resolver = context.getContentResolver();
        long photoId = 0;
        try (Cursor profile = resolver.query(Profile.CONTENT_URI, PROFILE_COLUMNS, null, null, null)) {
            if (profile != null && profile.moveToFirst()) {
                String photo = string(profile, 0);
                if (!photo.isEmpty()) draft.photoUri = Uri.parse(photo);
                photoId = profile.getLong(1);
                draft.ringtone = profile.getString(2);
                draft.originalRingtone = draft.ringtone;
            }
        }
        try (Cursor raws = resolver.query(Profile.CONTENT_RAW_CONTACTS_URI, RAW_COLUMNS,
                RawContacts.DELETED + "=0", null, RawContacts._ID)) {
            while (raws != null && raws.moveToNext()) {
                boolean local = draft.local.matches(raws, 1);
                if (draft.rawId == 0 || local) {
                    draft.rawId = raws.getLong(0);
                    if (local) break;
                }
            }
        }
        if (draft.rawId == 0) return;

        try (Cursor cursor = resolver.query(PROFILE_DATA, DATA_COLUMNS, null, null,
                Data.IS_SUPER_PRIMARY + " DESC, " + Data.IS_PRIMARY + " DESC, " + Data._ID)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String mime = string(cursor, 3);
                Stored row = new Stored(id, cursor.getInt(2), string(cursor, 4), string(cursor, 7));
                switch (mime) {
                    case StructuredName.CONTENT_ITEM_TYPE:
                        draft.nameRow = prefer(draft.nameRow, row, cursor.getLong(1), draft.rawId);
                        break;
                    case Organization.CONTENT_ITEM_TYPE:
                        draft.organizationRow = prefer(draft.organizationRow, row, cursor.getLong(1), draft.rawId);
                        break;
                    case Note.CONTENT_ITEM_TYPE:
                        draft.noteRow = prefer(draft.noteRow, row, cursor.getLong(1), draft.rawId);
                        break;
                    case Photo.CONTENT_ITEM_TYPE:
                        if (id == photoId || (photoId == 0 && draft.photoRow == null
                                && cursor.getLong(1) == draft.rawId)) draft.photoRow = row;
                        break;
                    default:
                        Kind kind = Kind.forMime(mime);
                        if (kind == null || (kind == Kind.BIRTHDAY && cursor.getInt(5) != Event.TYPE_BIRTHDAY)) break;
                        String label = kind == Kind.SOCIAL && cursor.getInt(8) != Im.PROTOCOL_CUSTOM
                                && !cursor.isNull(8)
                                ? Im.getProtocolLabel(context.getResources(), cursor.getInt(8), "").toString()
                                : string(cursor, kind == Kind.SOCIAL ? 9 : 6);
                        Entry entry = new Entry(id, row.value, cursor.getInt(5), label);
                        draft.entries(kind).add(entry);
                        draft.originals.put(id, new OriginalEntry(row, kind, entry.type, label));
                        break;
                }
            }
        }
        if (draft.nameRow != null) draft.name = draft.nameRow.value;
        if (draft.organizationRow != null) {
            draft.company = draft.organizationRow.value;
            draft.title = draft.organizationRow.secondary;
        }
        if (draft.noteRow != null) draft.note = draft.noteRow.value;
    }

    private static Stored prefer(Stored first, Stored row, long rawId, long preferredRawId) {
        if (first == null || (!first.preferred && rawId == preferredRawId)) {
            row.preferred = rawId == preferredRawId;
            return row;
        }
        return first;
    }

    static Uri save(Context context, Draft draft) throws RemoteException, OperationApplicationException {
        if (draft.rawId == 0 && !draft.hasData()) throw new IllegalArgumentException("Contact has no data");
        ContentResolver resolver = context.getContentResolver();
        Uri rawUri = draft.profile ? Profile.CONTENT_RAW_CONTACTS_URI : RawContacts.CONTENT_URI;
        Uri dataUri = draft.profile ? PROFILE_DATA : Data.CONTENT_URI;
        ArrayList<ContentProviderOperation> edits = new ArrayList<>();
        if (draft.rawId == 0) {
            ContentValues raw = new ContentValues();
            raw.put(RawContacts.ACCOUNT_NAME, draft.local.name);
            raw.put(RawContacts.ACCOUNT_TYPE, draft.local.type);
            putRingtone(raw, draft.ringtone, null);
            edits.add(ContentProviderOperation.newInsert(rawUri).withValues(raw).build());
        }

        ContentValues name = changedValue(draft.name, draft.nameRow, StructuredName.DISPLAY_NAME);
        if (draft.nameRow != null && name.containsKey(StructuredName.DISPLAY_NAME)
                && name.getAsString(StructuredName.DISPLAY_NAME) == null) {
            name.putNull(StructuredName.GIVEN_NAME);
            name.putNull(StructuredName.FAMILY_NAME);
            name.putNull(StructuredName.MIDDLE_NAME);
            name.putNull(StructuredName.PREFIX);
            name.putNull(StructuredName.SUFFIX);
        }
        append(edits, dataUri, draft, StructuredName.CONTENT_ITEM_TYPE, draft.nameRow, name);
        ContentValues organization = changedValue(draft.company, draft.organizationRow, Organization.COMPANY);
        putChange(organization, Organization.TITLE, draft.title,
                draft.organizationRow == null ? "" : draft.organizationRow.secondary);
        append(edits, dataUri, draft, Organization.CONTENT_ITEM_TYPE, draft.organizationRow, organization);
        ContentValues note = changedValue(draft.note, draft.noteRow, Note.NOTE);
        append(edits, dataUri, draft, Note.CONTENT_ITEM_TYPE, draft.noteRow, note);

        for (Kind kind : Kind.values()) appendEntries(edits, dataUri, draft, kind);
        appendPhoto(edits, dataUri, draft);
        for (Group group : draft.availableGroups) {
            if (!draft.groupIds.contains(group.id)) continue;
            ContentValues membership = new ContentValues(1);
            membership.put(GroupMembership.GROUP_ROW_ID, group.id);
            append(edits, dataUri, draft, GroupMembership.CONTENT_ITEM_TYPE, null, membership);
        }

        if (draft.profile && draft.rawId != 0) {
            ContentValues ringtone = new ContentValues(1);
            putRingtone(ringtone, draft.ringtone, draft.originalRingtone);
            if (ringtone.size() > 0) edits.add(ContentProviderOperation.newUpdate(Profile.CONTENT_URI)
                    .withValues(ringtone).withExpectedCount(1).build());
        }
        if (edits.isEmpty()) return Profile.CONTENT_URI;
        ContentProviderResult[] result = resolver.applyBatch(ContactsContract.AUTHORITY, edits);
        if (draft.profile) return Profile.CONTENT_URI;
        Uri inserted = result[0].uri;
        if (inserted == null) throw new OperationApplicationException("Contact was not created");
        return inserted;
    }

    private static void appendEntries(ArrayList<ContentProviderOperation> edits, Uri uri, Draft draft,
            Kind kind) {
        Set<Long> current = new LinkedHashSet<>();
        for (Entry entry : draft.entries(kind)) {
            OriginalEntry original = draft.originals.get(entry.id);
            if (entry.id != 0 && (original == null || original.kind != kind)) {
                throw new IllegalArgumentException("Contact changed while editing");
            }
            if (clean(entry.value).isEmpty() && (original == null || !clean(original.row.value).isEmpty())) continue;
            if (original != null && !current.add(entry.id)) throw new IllegalArgumentException("Duplicate contact row");
            ContentValues changed = changedValue(entry.value, original == null ? null : original.row, Data.DATA1);
            int type = kind == Kind.BIRTHDAY ? Event.TYPE_BIRTHDAY : entry.type;
            if (original == null || original.type != type) changed.put(Data.DATA2, type);
            String label = clean(entry.label);
            if (kind == Kind.SOCIAL) {
                if (original == null || !label.equals(original.label)) {
                    changed.put(Im.PROTOCOL, Im.PROTOCOL_CUSTOM);
                    changed.put(Im.CUSTOM_PROTOCOL, label);
                }
            } else if (kind != Kind.BIRTHDAY && kind != Kind.WEBSITE) {
                String oldLabel = original == null ? "" : original.label;
                if (type == 0 || original == null || original.type != type) {
                    putChange(changed, Data.DATA3, type == 0 ? label : "", oldLabel);
                }
            }
            append(edits, uri, draft, kind.mime, original == null ? null : original.row, changed);
        }
        for (Map.Entry<Long, OriginalEntry> item : draft.originals.entrySet()) {
            if (item.getValue().kind != kind || current.contains(item.getKey())) continue;
            // Deleting a primary row can alter the version of another row in the same batch.
            // For removal, match the provider ID instead of its version.
            edits.add(ContentProviderOperation.newDelete(uri)
                    .withSelection(Data._ID + "=?", new String[]{Long.toString(item.getKey())})
                    .withExpectedCount(1).build());
        }
    }

    private static void appendPhoto(ArrayList<ContentProviderOperation> edits, Uri uri, Draft draft) {
        if (draft.photo == null) return;
        if (draft.photo.length == 0) {
            ContentValues photo = new ContentValues(1);
            photo.putNull(Photo.PHOTO);
            if (draft.photoRow != null) append(edits, uri, draft, Photo.CONTENT_ITEM_TYPE, draft.photoRow, photo);
            return;
        }
        ContentValues photo = new ContentValues(3);
        photo.put(Photo.PHOTO, resizedPhoto(draft.photo));
        photo.put(Data.IS_PRIMARY, 1);
        photo.put(Data.IS_SUPER_PRIMARY, 1);
        append(edits, uri, draft, Photo.CONTENT_ITEM_TYPE, draft.photoRow, photo);
    }

    private static byte[] resizedPhoto(byte[] source) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(source, 0, source.length, options);
        int longest = Math.max(options.outWidth, options.outHeight);
        if (longest <= 0) throw new IllegalArgumentException("Invalid contact photo");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (longest / options.inSampleSize > 1440) options.inSampleSize *= 2;
        Bitmap decoded = BitmapFactory.decodeByteArray(source, 0, source.length, options);
        if (decoded == null) throw new IllegalArgumentException("Invalid contact photo");
        Bitmap bitmap = decoded;
        try {
            int edge = Math.max(decoded.getWidth(), decoded.getHeight());
            if (edge > 720) {
                float scale = 720f / edge;
                bitmap = Bitmap.createScaledBitmap(decoded, Math.max(1, Math.round(decoded.getWidth() * scale)),
                        Math.max(1, Math.round(decoded.getHeight() * scale)), true);
            }
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 83, encoded)) {
                throw new IllegalArgumentException("Could not encode contact photo");
            }
            return encoded.toByteArray();
        } finally {
            if (bitmap != decoded) bitmap.recycle();
            decoded.recycle();
        }
    }

    private static void append(ArrayList<ContentProviderOperation> edits, Uri uri, Draft draft,
            String mime, Stored previous, ContentValues values) {
        if (values.size() == 0) return;
        if (previous != null) {
            edits.add(matchRow(ContentProviderOperation.newUpdate(uri), previous).withValues(values).build());
            return;
        }
        ContentProviderOperation.Builder insert = ContentProviderOperation.newInsert(uri)
                .withValues(values).withValue(Data.MIMETYPE, mime);
        if (draft.rawId == 0) insert.withValueBackReference(Data.RAW_CONTACT_ID, 0);
        else insert.withValue(Data.RAW_CONTACT_ID, draft.rawId);
        edits.add(insert.build());
    }

    private static ContentProviderOperation.Builder matchRow(ContentProviderOperation.Builder builder,
            Stored previous) {
        return builder.withSelection(Data._ID + "=? AND " + Data.DATA_VERSION + "=?",
                new String[]{Long.toString(previous.id), Integer.toString(previous.version)})
                .withExpectedCount(1);
    }

    private static void putRingtone(ContentValues values, String current, String previous) {
        if (!Objects.equals(current, previous)) values.put(Contacts.CUSTOM_RINGTONE, current);
    }

    private static ContentValues changedValue(String input, Stored previous, String column) {
        ContentValues values = new ContentValues();
        putChange(values, column, input, previous == null ? "" : previous.value);
        return values;
    }

    private static void putChange(ContentValues values, String column, String input, String previous) {
        String value = clean(input);
        if (!value.equals(clean(previous))) values.put(column, value.isEmpty() ? null : value);
    }

    private static String string(Cursor cursor, int column) {
        String value = cursor.getString(column);
        return value == null ? "" : value;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    static final class Draft {
        final boolean profile;
        String name = "";
        String company = "";
        String title = "";
        String note = "";
        String ringtone;
        Uri photoUri;
        byte[] photo;
        final List<Entry> phones = new ArrayList<>();
        final List<Entry> emails = new ArrayList<>();
        final List<Entry> websites = new ArrayList<>();
        final List<Entry> socials = new ArrayList<>();
        final List<Entry> addresses = new ArrayList<>();
        final List<Entry> birthdays = new ArrayList<>();
        final List<Entry> relationships = new ArrayList<>();
        final List<Group> availableGroups;
        final Set<Long> groupIds = new LinkedHashSet<>();

        private final Account local;
        private final Map<Long, OriginalEntry> originals = new LinkedHashMap<>();
        private long rawId;
        private Stored nameRow, organizationRow, noteRow, photoRow;
        private String originalRingtone;

        private Draft(boolean profile, Account local, List<Group> availableGroups) {
            this.profile = profile;
            this.local = local;
            this.availableGroups = Collections.unmodifiableList(availableGroups);
        }

        boolean hasData() {
            if ((photo != null && photo.length > 0) || (photo == null && photoUri != null)
                    || !clean(name).isEmpty() || !clean(company).isEmpty()
                    || !clean(title).isEmpty() || !clean(note).isEmpty()) return true;
            for (Kind kind : Kind.values()) {
                for (Entry entry : entries(kind)) if (!clean(entry.value).isEmpty()) return true;
            }
            return false;
        }

        boolean hasProfile() {
            return profile && rawId != 0;
        }

        private List<Entry> entries(Kind kind) {
            switch (kind) {
                case PHONE: return phones;
                case EMAIL: return emails;
                case WEBSITE: return websites;
                case SOCIAL: return socials;
                case ADDRESS: return addresses;
                case BIRTHDAY: return birthdays;
                case RELATION: return relationships;
            }
            throw new AssertionError(kind);
        }
    }

    static final class Entry {
        final long id;
        String value;
        int type;
        String label;

        Entry(long id, String value, int type, String label) {
            this.id = id;
            this.value = value;
            this.type = type;
            this.label = label;
        }

        Entry(String value, int type, String label) { this(0, value, type, label); }

        Entry(String value, int type) { this(0, value, type, ""); }
    }

    static final class Group {
        final long id;
        final String title;

        private Group(long id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private enum Kind {
        PHONE(Phone.CONTENT_ITEM_TYPE), EMAIL(Email.CONTENT_ITEM_TYPE), WEBSITE(Website.CONTENT_ITEM_TYPE),
        SOCIAL(Im.CONTENT_ITEM_TYPE), ADDRESS(StructuredPostal.CONTENT_ITEM_TYPE),
        BIRTHDAY(Event.CONTENT_ITEM_TYPE), RELATION(Relation.CONTENT_ITEM_TYPE);

        final String mime;

        Kind(String mime) { this.mime = mime; }

        static Kind forMime(String mime) {
            for (Kind kind : values()) if (kind.mime.equals(mime)) return kind;
            return null;
        }
    }

    private static final class Stored {
        final long id;
        final int version;
        final String value, secondary;
        boolean preferred;

        Stored(long id, int version, String value, String secondary) {
            this.id = id;
            this.version = version;
            this.value = value;
            this.secondary = secondary;
        }
    }

    private static final class OriginalEntry {
        final Stored row;
        final Kind kind;
        final int type;
        final String label;

        OriginalEntry(Stored row, Kind kind, int type, String label) {
            this.row = row;
            this.kind = kind;
            this.type = type;
            this.label = label;
        }
    }

    private static final class Account {
        final String name, type, dataSet;

        Account(String name, String type, String dataSet) {
            this.name = name;
            this.type = type;
            this.dataSet = dataSet;
        }

        boolean matches(Cursor cursor, int offset) {
            return Objects.equals(name, cursor.getString(offset))
                    && Objects.equals(type, cursor.getString(offset + 1))
                    && Objects.equals(dataSet, cursor.getString(offset + 2));
        }
    }
}
