package com.hanxing.mifit;

import android.app.Activity;

import androidx.compose.ui.platform.ComposeView;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.savedstate.SavedStateRegistryOwner;

final class ComposeOwners {
    private ComposeOwners() {
    }

    static void bind(ComposeView view, Activity activity) {
        if (activity instanceof LifecycleOwner) {
            androidx.lifecycle.ViewTreeLifecycleOwner.set(view, (LifecycleOwner) activity);
        }
        if (activity instanceof ViewModelStoreOwner) {
            androidx.lifecycle.ViewTreeViewModelStoreOwner.set(view, (ViewModelStoreOwner) activity);
        }
        if (activity instanceof SavedStateRegistryOwner) {
            androidx.savedstate.ViewTreeSavedStateRegistryOwner.set(view, (SavedStateRegistryOwner) activity);
        }
    }
}
