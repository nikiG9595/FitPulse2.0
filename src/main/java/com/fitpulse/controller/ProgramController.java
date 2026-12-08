package com.fitpulse.controller;

import com.fitpulse.model.dto.ProgramItemForm;
import com.fitpulse.service.WellnessService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

@Controller
public class ProgramController {
    private final WellnessService service;
    private final com.fitpulse.service.WeeklyMenuReader menuReader;

    public ProgramController(WellnessService s, com.fitpulse.service.WeeklyMenuReader reader) {
        service = s;
        menuReader = reader;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.fitpulse.service.ExerciseVideos exerciseVideos;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitpulse.service.FoodExclusionService foodExclusions;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitpulse.service.UserService personalizationUsers;

    @org.springframework.beans.factory.annotation.Autowired
    private com.fitpulse.service.PersonalDataService personalData;
    @org.springframework.beans.factory.annotation.Autowired
    private jakarta.validation.Validator validator;

    @ModelAttribute
    public void libraryMembership(Model model, org.springframework.security.core.Authentication authentication) {
        model.addAttribute("exerciseVideos", exerciseVideos.all());
        var programLinks = new java.util.LinkedHashMap<Long, Long>();
        var mealLinks = new java.util.LinkedHashMap<Long, Long>();
        var programCounts = new java.util.HashMap<Long, Integer>();
        var mealCounts = new java.util.HashMap<Long, Integer>();
        if (authentication != null && authentication.isAuthenticated() && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)) {
            for (var p : service.myPrograms())
                if (p.getSourceTemplate() != null) {
                    programLinks.merge(p.getSourceTemplate().getId(), p.getId(), Math::min);
                    programCounts.merge(p.getSourceTemplate().getId(), 1, Integer::sum);
                }
            for (var p : service.myMeals())
                if (p.getSourceTemplate() != null) {
                    mealLinks.merge(p.getSourceTemplate().getId(), p.getId(), Math::min);
                    mealCounts.merge(p.getSourceTemplate().getId(), 1, Integer::sum);
                }
        }
        model.addAttribute("myProgramLinks", programLinks);
        model.addAttribute("myMealLinks", mealLinks);
        model.addAttribute("legacyProgramDuplicates", programCounts.values().stream().filter(n -> n > 1).count());
        model.addAttribute("legacyMealDuplicates", mealCounts.values().stream().filter(n -> n > 1).count());
    }

    @PostMapping("/programs/my/{id}/remove")
    public String removeProgram(@PathVariable Long id, org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        service.removeProgram(id);
        flash.addFlashAttribute("success", "Личната програма е окончателно изтрита. Историята на завършените тренировки е запазена.");
        return "redirect:/programs/my";
    }

    @PostMapping("/meal-plans/my/{id}/remove")
    public String removeMeal(@PathVariable Long id, org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        service.removeMeal(id);
        flash.addFlashAttribute("success", "Хранителният режим е прекратен. Историята на дневния прием е запазена.");
        return "redirect:/meal-plans/my";
    }

    @GetMapping("/programs")
    public String library(@RequestParam(required = false) com.fitpulse.model.enums.FitnessGoal goal, @RequestParam(required = false) com.fitpulse.model.enums.ExperienceLevel level, @RequestParam(required = false) com.fitpulse.model.enums.TrainingLocation location, Model m) {
        m.addAttribute("templates", service.library());
        m.addAttribute("goal", goal);
        m.addAttribute("level", level);
        m.addAttribute("location", location);
        m.addAttribute("goals", com.fitpulse.model.enums.FitnessGoal.values());
        return "programs/library";
    }

    @GetMapping("/programs/{id}")
    public String preview(@PathVariable Long id, Model m) {
        var template = service.publishedProgram(id);
        m.addAttribute("template", template);
        m.addAttribute("sessions", com.fitpulse.service.TrainingSessions.templateSessions(service.programOutline(template)));
        return "programs/preview";
    }

    @PostMapping("/programs/{id}/copy")
    public String copy(@PathVariable Long id, org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        try {
            return "redirect:/programs/my/" + service.copyProgram(id);
        } catch (com.fitpulse.exception.FitPulseException e) {
            flash.addFlashAttribute("error", e.getMessage());
            return "redirect:/programs";
        }
    }

    @GetMapping("/programs/my")
    public String mine(Model m) {
        m.addAttribute("programs", service.myPrograms());
        return "programs/my";
    }

    @GetMapping("/meal-plans/my")
    public String myMeals(Model m) {
        m.addAttribute("mealPlans", service.myMeals());
        return "programs/my-meals";
    }

    @GetMapping("/programs/my/{id}")
    public String details(@PathVariable Long id, Model m) {
        var program = service.ownedProgram(id);
        m.addAttribute("program", program);
        m.addAttribute("sessions", com.fitpulse.service.TrainingSessions.personalSessions(program));
        m.addAttribute("programItemForm", new ProgramItemForm());
        return "programs/details";
    }

    @PostMapping("/programs/my/{id}/items")
    public String addItem(@PathVariable Long id, @Valid @ModelAttribute ProgramItemForm form) {
        service.addProgramItem(id, form);
        return "redirect:/programs/my/" + id;
    }

    @PostMapping("/programs/my/{id}/items/{itemId}")
    public String updateItem(@PathVariable Long id, @PathVariable Long itemId, @Valid @ModelAttribute ProgramItemForm form) {
        service.updateProgramItem(id, itemId, form);
        return "redirect:/programs/my/" + id;
    }

    @PostMapping("/programs/my/{id}/items/{itemId}/delete")
    public String deleteItem(@PathVariable Long id, @PathVariable Long itemId) {
        service.deleteProgramItem(id, itemId);
        return "redirect:/programs/my/" + id;
    }

    @PostMapping("/programs/my/{id}/calendar")
    public String calendar(@PathVariable Long id, @RequestParam int day, @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm") LocalDateTime startsAt) {
        service.addDayToCalendar(id, day, startsAt);
        return "redirect:/calendar";
    }

    @PostMapping("/programs/my/{id}/settings")
    public String settings(@PathVariable Long id, @RequestParam String name, @RequestParam(defaultValue = "false") boolean active) {
        service.programSettings(id, name, active);
        return "redirect:/programs/my/" + id;
    }

    @GetMapping("/meal-plans")
    public String meals(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) com.fitpulse.model.enums.FitnessGoal goal, Model m) {
        var library = service.mealLibrary();
        var filtered = library.stream().filter(p -> goal == null || p.getGoal() == goal).toList();
        m.addAttribute("mealTemplates", filtered);

        m.addAttribute("goal", goal);
        var covers = new java.util.LinkedHashMap<Long, String>();
        var fallbackCovers = new java.util.LinkedHashMap<Long, String>();
        for (var template : filtered) {
            covers.put(template.getId(), menuReader.cover(template));
            fallbackCovers.put(template.getId(), menuReader.fallbackCover(template));
        }
        m.addAttribute("mealCovers", covers);
        m.addAttribute("mealFallbackCovers", fallbackCovers);
        m.addAttribute("goals", library.stream().map(p -> p.getGoal()).distinct().toList());
        m.addAttribute("total", library.size());
        return "programs/meals";
    }

    @GetMapping("/meal-plans/{id}")
    public String mealDetails(@PathVariable Long id, Model m) {
        var meal = service.mealTemplate(id);
        if (!meal.isActive())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        m.addAttribute("meal", meal);
        m.addAttribute("weeklyMenu", menuReader.read(meal));
        m.addAttribute("mealCover", menuReader.cover(meal));
        m.addAttribute("mealFallbackCover", menuReader.fallbackCover(meal));
        m.addAttribute("mealSections", java.util.Arrays.stream(meal.getMeals().split("[;\\r\\n]+")).map(String::strip).filter(s -> !s.isEmpty()).toList());
        return "programs/meal-details";
    }

    @GetMapping("/meal-plans/{id}/recipe")
    public String recipe(@PathVariable Long id, @RequestParam int day, @RequestParam int meal, Model m) {
        var template = service.mealTemplate(id);
        if (!template.isActive())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        var menu = menuReader.read(template);
        if (day < 0 || day >= menu.days().size() || meal < 0 || meal >= menu.days().get(day).meals().size())
            throw new com.fitpulse.exception.FitPulseException("Храненето не е намерено.");
        m.addAttribute("cookingMeal", menu.days().get(day).meals().get(meal));
        m.addAttribute("returnPath", "/meal-plans/" + id + "#menu-day-" + day);
        m.addAttribute("personal", false);
        return "programs/recipe";
    }

    private static final String MEAL_DRAFT = "fitpulse.mealPersonalization";

    private record MealDraft(java.util.UUID user, Long templateId, String inputKey, String token,
                             com.fitpulse.service.MealPersonalizationService.Preview preview, Long savedId) {
    }

    @InitBinder("personalization")
    public void personalizationFields(org.springframework.web.bind.WebDataBinder binder) {
        binder.setAllowedFields("sex", "birthDate", "height", "weight", "activity", "eligible");
    }

    @GetMapping("/meal-plans/{id}/personalize")
    public String personalize(@PathVariable Long id, Model model, jakarta.servlet.http.HttpSession session) {
        synchronized (session) {
            session.removeAttribute(MEAL_DRAFT);
        }
        var form=new com.fitpulse.model.dto.MealPersonalizationForm();
        loadPersonalData(form);
        model.addAttribute("personalization", form);
        return personalizationPage(id, model);
    }

    private void loadPersonalData(com.fitpulse.model.dto.MealPersonalizationForm form) {
        form.setEligible(true);
        var user=personalizationUsers.getCurrentUser();
        if(user.getSex()!=null)form.setSex(user.getSex());
        if(user.getBirthDate()!=null)form.setBirthDate(user.getBirthDate());
        if(user.getHeight()!=null)form.setHeight(user.getHeight());
        var currentWeight=personalData.weight(user);
        if(currentWeight!=null)form.setWeight(currentWeight);
        if(form.getBirthDate()!=null)form.setAge(java.time.Period.between(form.getBirthDate(),java.time.LocalDate.now()).getYears());
    }

    private String personalizationPage(Long id, Model model) {
        model.addAttribute("personalProfile", personalizationUsers.getCurrentUser());
        model.addAttribute("profileWeight", personalData.weight(personalizationUsers.getCurrentUser()));
        var meal = service.mealTemplate(id);
        if (!meal.isActive())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        model.addAttribute("meal", meal);
        model.addAttribute("originalCalories", service.mealCalories(id));
        model.addAttribute("savedCopy", service.savedMealCopy(id));
        return "programs/personalize-meal";
    }

    @PostMapping("/meal-plans/{id}/weight")
    public org.springframework.http.ResponseEntity<?> updateWeight(@PathVariable Long id, @RequestParam java.math.BigDecimal weight, jakarta.servlet.http.HttpServletRequest request) {
        service.mealTemplate(id);
        if(weight.compareTo(new java.math.BigDecimal("35"))<0 || weight.compareTo(new java.math.BigDecimal("300"))>0 || weight.stripTrailingZeros().scale()>2)
            return org.springframework.http.ResponseEntity.badRequest().body(java.util.Map.of("error","Въведи тегло от 35 до 300 кг с до два десетични знака."));
        personalData.saveWeight(personalizationUsers.getCurrentUser(),weight);
        request.getSession().removeAttribute(MEAL_DRAFT);
        if(java.util.Optional.ofNullable(request.getHeader("Accept")).orElse("").contains("application/json"))
            return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(java.util.Map.of("weight",weight));
        return org.springframework.http.ResponseEntity.status(303).location(java.net.URI.create(request.getContextPath()+"/meal-plans/"+id+"/personalize")).build();
    }

    @PostMapping("/meal-plans/{id}/copy")
    public String copyMeal(@PathVariable Long id,
                           @ModelAttribute("personalization") com.fitpulse.model.dto.MealPersonalizationForm form,
                           org.springframework.validation.BindingResult binding, @RequestParam(defaultValue = "calculate") String action,
                           @RequestParam(defaultValue = "") String previewToken, Model model, jakarta.servlet.http.HttpSession session,
                           org.springframework.security.core.Authentication authentication, org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        synchronized (session) {
            if (authentication == null || !authentication.isAuthenticated() || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)
                throw new org.springframework.security.access.AccessDeniedException("Необходим е вход.");
            loadPersonalData(form);
            if(action.equals("confirm"))form.setWeight(personalData.weight(personalizationUsers.getCurrentUser()));
            if(form.getBirthDate()==null)binding.rejectValue("birthDate","required","Въведи дата на раждане.");
            for(var violation:validator.validate(form)) {
                String field=violation.getPropertyPath().toString();
                if(!binding.hasFieldErrors(field))binding.rejectValue(field,"invalid",violation.getMessage());
            }
            if (binding.hasErrors() || (!action.equals("calculate") && !action.equals("confirm"))) {
                session.removeAttribute(MEAL_DRAFT);
                if (!binding.hasErrors()) model.addAttribute("error", "Изберете изчисляване или добавяне.");
                return personalizationPage(id, model);
            }
            String inputKey = com.fitpulse.service.MealPersonalizationService.inputKey(form);
            var userId = personalizationUsers.getCurrentUser().getId();
            try {
                if (action.equals("calculate")) {
                    session.removeAttribute(MEAL_DRAFT);
                    var preview = service.mealPreview(id, form);
                    var profile=personalizationUsers.getCurrentUserProfileUpdateRequest();
                    profile.setSex(form.getSex());profile.setBirthDate(form.getBirthDate());profile.setHeight(form.getHeight());profile.setWeight(form.getWeight());
                    personalizationUsers.updateCurrentUserProfile(profile);
                    String token = java.util.UUID.randomUUID().toString();
                    session.setAttribute(MEAL_DRAFT, new MealDraft(userId, id, inputKey, token, preview, null));
                    model.addAttribute("preview", preview);
                    model.addAttribute("previewToken", token);
                    return personalizationPage(id, model);
                }
                Object stored = session.getAttribute(MEAL_DRAFT);
                if (!(stored instanceof MealDraft draft) || !draft.user().equals(userId) || !draft.templateId().equals(id) || !draft.token().equals(previewToken) || !draft.inputKey().equals(inputKey) || !service.freshMealPreview(draft.preview()) || !draft.preview().canSave())
                    throw new com.fitpulse.exception.FitPulseException("Данните или изчислението са променени или изтекли. Натиснете „Изчисли калориите“ отново.");
                if (draft.savedId() != null) return "redirect:/meal-plans/my/" + draft.savedId();
                Long copiedId = service.copyMeal(id, draft.preview());
                session.setAttribute(MEAL_DRAFT, new MealDraft(draft.user(), id, inputKey, draft.token(), draft.preview(), copiedId));
                flash.addFlashAttribute("success", "Личният режим е добавен с показаните персонализирани грамажи и реалните хранителни стойности.");
                // Foods on the "Не ям" list are swapped right away in the new plan.
                var avoided = foodExclusions.reapply();
                if (avoided.changedMeals() > 0 || !avoided.unresolved().isEmpty()) {
                    flash.addFlashAttribute("exclusionChanged", avoided.changedMeals());
                    flash.addFlashAttribute("exclusionUnresolved", avoided.unresolved());
                }
                return "redirect:/meal-plans/my/" + copiedId;
            } catch (com.fitpulse.exception.FitPulseException e) {
                session.removeAttribute(MEAL_DRAFT);
                model.addAttribute("error", e.getMessage());
                return personalizationPage(id, model);
            }
        }
    }

    @PostMapping("/meal-plans/my/{id}")
    public String editMeal(@PathVariable Long id, @RequestParam String name, @RequestParam String meals, @RequestParam String exampleFoods, org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        service.updateMeal(id, name, meals, exampleFoods);
        flash.addFlashAttribute("success", "Личният ти хранителен режим е запазен.");
        return "redirect:/meal-plans/my";
    }
}
