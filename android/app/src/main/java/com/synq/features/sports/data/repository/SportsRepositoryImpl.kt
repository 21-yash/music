package com.synq.features.sports.data.repository

import com.synq.core.domain.AppErrorException
import com.synq.core.domain.AppResult
import com.synq.data.remote.safeApiCall
import com.synq.features.sports.data.api.SportsApi
import com.synq.features.sports.domain.model.MatchSummary
import com.synq.features.sports.domain.repository.SportsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SportsRepositoryImpl @Inject constructor(
    private val api: SportsApi
) : SportsRepository {

    override fun getMatches(filter: String): Flow<Result<List<MatchSummary>>> = flow {
        val result = safeApiCall { api.getMatches(filter) }
        
        when (result) {
            is AppResult.Success -> {
                val domainMatches = result.data.matches.map { it.toDomain() }
                emit(Result.success(domainMatches))
            }
            is AppResult.Error -> {
                emit(Result.failure(AppErrorException(result.error)))
            }
        }
    }
    override fun getMatchDetails(matchId: String): Flow<Result<com.synq.features.sports.domain.model.MatchDetails>> = flow {
        val result = safeApiCall { api.getMatchDetails(matchId) }
        when (result) {
            is AppResult.Success -> emit(Result.success(result.data.match.toDomain()))
            is AppResult.Error -> emit(Result.failure(AppErrorException(result.error)))
        }
    }

    override fun getScorecard(matchId: String): Flow<Result<com.synq.features.sports.domain.model.Scorecard>> = flow {
        val result = safeApiCall { api.getScorecard(matchId) }
        when (result) {
            is AppResult.Success -> emit(Result.success(result.data.scorecard.toDomain()))
            is AppResult.Error -> emit(Result.failure(AppErrorException(result.error)))
        }
    }

    override fun getSquads(matchId: String): Flow<Result<com.synq.features.sports.domain.model.Squad>> = flow {
        val result = safeApiCall { api.getSquads(matchId) }
        when (result) {
            is AppResult.Success -> emit(Result.success(result.data.squads.toDomain()))
            is AppResult.Error -> emit(Result.failure(AppErrorException(result.error)))
        }
    }

    override fun getHighlights(matchId: String): Flow<Result<List<com.synq.features.sports.domain.model.MatchHighlight>>> = flow {
        val result = safeApiCall { api.getHighlights(matchId) }
        when (result) {
            is AppResult.Success -> emit(Result.success(result.data.highlights.map { it.toDomain() }))
            is AppResult.Error -> emit(Result.failure(AppErrorException(result.error)))
        }
    }
}
