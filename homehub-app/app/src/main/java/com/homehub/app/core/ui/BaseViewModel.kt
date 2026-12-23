package com.homehub.app.core.ui

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.homehub.app.core.util.Result

/**
 * Base [ViewModel] providing common [LiveData]-backed state helpers.
 *
 * Uses [LiveData] from `androidx.lifecycle` (already bundled via AppCompat)
 * so no additional coroutine/Flow dependencies are required.
 */
abstract class BaseViewModel : ViewModel() {

    protected fun <T> MutableLiveData<Result<T>>.postLoading() {
        postValue(Result.Loading)
    }

    protected fun <T> MutableLiveData<Result<T>>.postSuccess(data: T) {
        postValue(Result.Success(data))
    }

    protected fun <T> MutableLiveData<Result<T>>.postError(message: String, cause: Throwable? = null) {
        postValue(Result.Error(message, cause))
    }

    protected fun <T> MutableLiveData<T>.asLiveData(): LiveData<T> = this
}
