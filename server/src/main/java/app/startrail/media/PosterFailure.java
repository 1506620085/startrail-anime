package app.startrail.media;

final class PosterFailure extends RuntimeException {
    final String code;
    final long retry;
    PosterFailure(String code){this(code,0);}
    PosterFailure(String code,long retry){
        super(code);
        this.code=code;
        this.retry=retry;
    }
}
