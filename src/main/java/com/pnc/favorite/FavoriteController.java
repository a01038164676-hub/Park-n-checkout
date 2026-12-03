package com.pnc.favorite;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.ApiResponse;
import com.pnc.favorite.FavoriteDtos.FavoriteDto;
import com.pnc.favorite.FavoriteDtos.FavoriteRequest;

import jakarta.validation.Valid;

/** 즐겨찾기 주차장 (로그인 필요: 회원·비회원 모두) */
@RestController
@RequestMapping("/favorite")
public class FavoriteController {

    private final FavoriteService favoriteService;

    public FavoriteController(FavoriteService favoriteService) {
        this.favoriteService = favoriteService;
    }

    /** 저장한 순서대로 */
    @GetMapping
    public ApiResponse<List<FavoriteDto>> list(@AuthenticationPrincipal AuthPrincipal p) {
        return ApiResponse.ok(favoriteService.list(p));
    }

    @PostMapping
    public ApiResponse<FavoriteDto> add(@AuthenticationPrincipal AuthPrincipal p, @Valid @RequestBody FavoriteRequest req) {
        return ApiResponse.ok("즐겨찾기에 저장했습니다.", favoriteService.add(p, req.lotId()));
    }

    @DeleteMapping("/{lotId}")
    public ApiResponse<Void> remove(@AuthenticationPrincipal AuthPrincipal p, @PathVariable Long lotId) {
        favoriteService.remove(p, lotId);
        return ApiResponse.ok("즐겨찾기에서 뺐습니다.", null);
    }
}
