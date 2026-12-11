// Stands in for AndroidX's, which SkyStream's stand-ins of Android lack: a set of choices, kept as a string set.
package androidx.preference;

import android.content.Context;
import android.util.AttributeSet;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class MultiSelectListPreference extends DialogPreference {
    private CharSequence[] entries;
    private CharSequence[] entryValues;
    private final Set<String> values = new HashSet<>();

    public MultiSelectListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) { super(context, attrs, defStyleAttr, defStyleRes); }
    public MultiSelectListPreference(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }
    public MultiSelectListPreference(Context context, AttributeSet attrs) { super(context, attrs); }
    public MultiSelectListPreference(Context context) { super(context); }

    public void setEntries(CharSequence[] entries) { this.entries = entries; }
    public CharSequence[] getEntries() { return entries; }
    public void setEntryValues(CharSequence[] entryValues) { this.entryValues = entryValues; }
    public CharSequence[] getEntryValues() { return entryValues; }
    public void setValues(Set<String> values) { this.values.clear(); if (values != null) this.values.addAll(values); persistStringSet(this.values); notifyChanged(); }
    public Set<String> getValues() { return values; }
    public int findIndexOfValue(String value) { return entryValues == null ? -1 : Arrays.asList(entryValues).indexOf(value); }
    public boolean[] getSelectedItems() {
        boolean[] on = new boolean[entryValues == null ? 0 : entryValues.length];
        for (int i = 0; i < on.length; i++) on[i] = values.contains(entryValues[i].toString());
        return on;
    }
    @SuppressWarnings("unchecked")
    @Override protected void onSetInitialValue(Object defaultValue) { setValues(getPersistedStringSet(defaultValue instanceof Set ? (Set<String>) defaultValue : new HashSet<>())); }
}
