package org.joinmastodon.android.ui.feedchef;

import java.util.ArrayList;
import java.util.List;

public class SimpleLiveData<T> {
    public interface Observer<T> {
        void onChanged(T value);
    }

    private T value;
    private final List<Observer<T>> observers = new ArrayList<>();

    public SimpleLiveData() {}

    public SimpleLiveData(T value) {
        this.value = value;
    }

    public T getValue() {
        return value;
    }

    public void setValue(T value) {
        this.value = value;
        for (Observer<T> o : new ArrayList<>(observers)) {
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

    public void removeObserver(Observer<T> observer) {
        observers.remove(observer);
    }
}
