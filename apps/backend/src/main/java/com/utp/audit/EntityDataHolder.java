package com.utp.audit;

/**
 * Implemented by every module that keeps something from which an entity's whereabouts could be known. All of them run
 * in one transaction, so an erasure happens completely or not at all.
 */
public interface EntityDataHolder {

    void erase(Erasure erasure);
}
