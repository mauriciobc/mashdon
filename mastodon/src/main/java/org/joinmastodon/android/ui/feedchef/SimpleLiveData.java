package org.joinmastodon.android.ui.feedchef;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class SimpleLiveData<T> {
    public interface Observer<T> {
        void onChanged(T value);
    }

    private volatile T value;
    private final List<Observer<T>> observers = new CopyOnWriteArrayList<>();

    public SimpleLiveData() {}

    public SimpleLiveData(T value) {
        this.value = value;
    }

    public T getValue() {
        return value;
    }

    public void setValue(T value) {
        this.value = value;
        for (Observer<T> o : observers) {
            o.onChanged(value);
        }
    }

    public void postValue(T value) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> setValue(value));
    }

    public void observe(Observer<T> observer) {
        observers.add(observer);
        if (value != null) {
            observer.onChanged(value);
        }
    }

    /**
     * Lifecycle-aware observe: the observer is removed when the lifecycle is destroyed,
     * avoiding leaks when used from a Fragment (use getViewLifecycleOwner()).
     */
    public void observe(LifecycleOwner owner, Observer<T> observer) {
        if (owner.getLifecycle().getCurrentState() == Lifecycle.State.DESTROYED) {
            return;
        }
        observers.add(observer);
        owner.getLifecycle().addObserver((LifecycleEventObserver) (lifecycleOwner, event) -> {
            if (event == Lifecycle.Event.ON_DESTROY) {
                removeObserver(observer);
            }
        });
        if (value != null) {
            observer.onChanged(value);
        }
    }

    public void removeObserver(Observer<T> observer) {
        observers.remove(observer);
    }
}
