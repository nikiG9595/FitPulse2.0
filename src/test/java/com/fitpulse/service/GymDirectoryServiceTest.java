package com.fitpulse.service;
import com.fitpulse.exception.FitPulseException; import com.fitpulse.model.dto.*; import com.fitpulse.model.entity.*; import com.fitpulse.model.enums.ContentStatus; import com.fitpulse.repository.*; import org.junit.jupiter.api.*; import org.junit.jupiter.api.extension.ExtendWith; import org.mockito.*; import org.mockito.junit.jupiter.MockitoExtension; import java.util.*; import static org.junit.jupiter.api.Assertions.*; import static org.mockito.Mockito.*;
@ExtendWith(MockitoExtension.class) class GymDirectoryServiceTest {
 @Mock CityRepository cities; @Mock GymRepository gyms; @Mock GymPhotoRepository photos; @Mock ReviewRepository reviews; @Mock FavoriteGymRepository favorites; @Mock ReviewReportRepository reports; @Mock GymSuggestionRepository suggestions; @Mock UserService users; @Mock UserRepository userLocks; GymDirectoryService service;
 @BeforeEach void setup(){service=new GymDirectoryService(cities,gyms,photos,reviews,favorites,reports,suggestions,users);org.springframework.test.util.ReflectionTestUtils.setField(service,"userLocks",userLocks);}
 @Test void publishedGymOnly(){Gym g=new Gym();when(gyms.findBySlugAndStatus("x",ContentStatus.PUBLISHED)).thenReturn(Optional.of(g));assertSame(g,service.published("x"));assertThrows(FitPulseException.class,()->service.published("missing"));}
 @Test void favoriteToggleIsIdempotent(){User u=new User();Gym g=new Gym();g.setStatus(ContentStatus.PUBLISHED);when(users.getCurrentUser()).thenReturn(u);when(userLocks.lockForLibrary(u.getId())).thenReturn(Optional.of(u));when(gyms.findById(1L)).thenReturn(Optional.of(g));when(favorites.findByUserAndGym(u,g)).thenReturn(Optional.empty());service.toggleFavorite(1L);verify(favorites).save(any());FavoriteGym f=new FavoriteGym();when(favorites.findByUserAndGym(u,g)).thenReturn(Optional.of(f));service.toggleFavorite(1L);verify(favorites).delete(f);}
 @Test void editingACommentPreservesItsOldRating() {
  User user = new User();
  Gym gym = new Gym();
  gym.setStatus(ContentStatus.PUBLISHED);
  UserRepository locks = mock(UserRepository.class);
  org.springframework.test.util.ReflectionTestUtils.setField(service, "userLocks", locks);
  when(locks.lockForLibrary(user.getId())).thenReturn(Optional.of(user));
  when(users.getCurrentUser()).thenReturn(user);
  when(gyms.findById(1L)).thenReturn(Optional.of(gym));
  Review review = new Review();
  review.setRating(5);
  when(reviews.lockOwned(gym, user)).thenReturn(Optional.of(review));
  ReviewForm form = new ReviewForm();
  form.setComment("Great");
  service.review(1L, form);
  verify(reviews).save(review);
  assertEquals(5, review.getRating());
  assertEquals("Great", review.getComment());
  assertSame(user, review.getUser());
 }
 @Test void duplicateReportRejected(){User u=new User();Review r=new Review();Gym g=new Gym();g.setStatus(ContentStatus.PUBLISHED);r.setGym(g);when(users.getCurrentUser()).thenReturn(u);when(userLocks.lockForLibrary(u.getId())).thenReturn(Optional.of(u));when(reviews.findById(1L)).thenReturn(Optional.of(r));when(reports.existsByReviewAndReporter(r,u)).thenReturn(true);assertThrows(FitPulseException.class,()->service.report(1L,"spam"));}
 @Test void suggestionStartsPending(){GymSuggestionForm f=new GymSuggestionForm();f.setName("Gym");f.setCityName("Sofia");f.setAddress("Address");f.setDetails("Details");service.suggest(f);ArgumentCaptor<GymSuggestion> c=ArgumentCaptor.forClass(GymSuggestion.class);verify(suggestions).save(c.capture());assertEquals(ContentStatus.PENDING,c.getValue().getStatus());}
 @Test void photoRequiresSafeUrl(){assertThrows(FitPulseException.class,()->service.addPhoto(1L,"javascript:alert(1)","x"));Gym g=new Gym();when(gyms.findById(1L)).thenReturn(Optional.of(g));service.addPhoto(1L,"https://example.com/gym.jpg","Gym");verify(photos).save(any());}
}
