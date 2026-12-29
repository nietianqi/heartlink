package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.common.Body;
import org.springframework.web.bind.annotation.*;

/** 我们的故事：写、看、同意、撤下。 */
@RestController
@RequestMapping("/api/story")
public class StoryController {
    private final Stories stories;

    public StoryController(Stories stories) { this.stories = stories; }

    @GetMapping public Object mine(Member me) { me.needVerified(); return stories.mine(me); }
    @PostMapping public Object save(Member me, @RequestBody Body b) { me.needVerified(); stories.save(me, b); return stories.mine(me); }
    @PostMapping("/{id}/reply") public Object reply(Member me, @PathVariable long id, @RequestBody Body b) { stories.reply(me, id, b.flag("yes")); return stories.mine(me); }
    @PostMapping("/{id}/withdraw") public Object withdraw(Member me, @PathVariable long id) { stories.withdraw(me, id); return stories.mine(me); }
}
